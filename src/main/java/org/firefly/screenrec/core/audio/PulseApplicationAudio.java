package org.firefly.screenrec.core.audio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.firefly.screenrec.util.Log;
import org.firefly.screenrec.util.ProcessRunner;

import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.StandardSocketOptions;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Direct monitors of an application's live PulseAudio playback streams. */
public final class PulseApplicationAudio implements AutoCloseable {
    public static final String FORMAT = "pulse-application";
    private static final int SAMPLE_RATE = 48000;
    private static final ObjectMapper JSON = new ObjectMapper();

    private record Stream(int index, int sink, String applicationId, String label) { }

    private final Path directory;
    private final List<Monitor> monitors = new ArrayList<>();

    private PulseApplicationAudio(Path directory) {
        this.directory = directory;
    }

    public static Optional<List<AudioDevice>> applications(Path ffmpeg) {
        if (ffmpeg == null) return Optional.empty();
        try {
            if (!ProcessRunner.run(List.of("parec", "--version"), 3000).ok()) return Optional.empty();
            Map<String, AudioDevice> applications = new LinkedHashMap<>();
            for (Stream stream : streams()) {
                applications.putIfAbsent(stream.applicationId(), new AudioDevice(stream.applicationId(),
                        stream.label(), AudioDevice.Kind.APPLICATION_OUTPUT, FORMAT, stream.applicationId(), 2, SAMPLE_RATE));
            }
            return Optional.of(applications.values().stream()
                    .sorted(Comparator.comparing(AudioDevice::name, String.CASE_INSENSITIVE_ORDER)).toList());
        } catch (IOException e) {
            Log.debug("PulseAudio application enumeration unavailable: " + e.getMessage());
            return Optional.empty();
        }
    }

    private static JsonNode list(String type) throws IOException {
        var result = ProcessRunner.run(List.of("pactl", "--format=json", "list", type), 5000);
        if (!result.ok()) throw new IOException("Could not list PulseAudio " + type + ": " + result.stderr());
        JsonNode array = JSON.readTree(result.stdout());
        if (array == null || !array.isArray()) throw new IOException("Invalid PulseAudio " + type + " list");
        return array;
    }

    private static List<Stream> streams() throws IOException {
        List<Stream> streams = new ArrayList<>();
        for (JsonNode input : list("sink-inputs")) {
            int index = input.path("index").asInt(-1);
            int sink = input.path("sink").asInt(-1);
            if (index < 0 || sink < 0) continue;

            JsonNode properties = input.path("properties");
            String pid = properties.path("application.process.id").asText("");
            String binary = properties.path("application.process.binary").asText("");
            String name = properties.path("application.name").asText(binary);
            if (name.isBlank()) name = properties.path("media.name").asText("#" + index);
            String client = input.path("client").asText("");
            String id = pid.isBlank() ? "client:" + client + ":" + name : "pid:" + pid + ":" + binary;
            if (pid.isBlank() && (client.isBlank() || client.equals("4294967295"))) id = "stream:" + index + ":" + name;
            String label = pid.isBlank() ? name + " (#" + index + ")" : name + " (PID " + pid + ")";
            streams.add(new Stream(index, sink, id, label));
        }
        return streams;
    }

    public static PulseApplicationAudio start(AudioDevice application) throws IOException {
        Map<Integer, String> sources = new LinkedHashMap<>();
        for (JsonNode sink : list("sinks")) {
            String monitor = sink.path("monitor_source").asText("");
            if (!monitor.isBlank()) sources.put(sink.path("index").asInt(), monitor);
        }
        List<Stream> streams = streams().stream().filter(s -> s.applicationId().equals(application.id())).toList();
        if (streams.isEmpty()) throw new IOException("The selected application has no active PulseAudio playback streams");
        PulseApplicationAudio capture = new PulseApplicationAudio(Files.createTempDirectory("screenrec-audio-"));
        try {
            for (Stream stream : streams) {
                String source = sources.get(stream.sink());
                if (source == null) throw new IOException("No monitor for PulseAudio playback stream " + stream.index());
                Path socket = capture.directory.resolve(stream.index() + ".sock");
                capture.monitors.add(new Monitor(socket, stream.index(), source));
            }
            return capture;
        } catch (IOException | RuntimeException e) {
            capture.close();
            throw e;
        }
    }

    public List<AudioDevice> inputs() {
        return monitors.stream().map(m -> new AudioDevice(m.path.toString(), "", AudioDevice.Kind.SYSTEM_OUTPUT,
                "s16le", "unix:" + m.path, 2, SAMPLE_RATE)).toList();
    }

    public void pause(boolean paused) {
        for (Monitor monitor : monitors) {
            monitor.paused = paused;
            if (paused) monitor.samples.clear();
        }
    }

    @Override
    public void close() {
        monitors.forEach(Monitor::close);
        delete(directory);
    }

    private static void delete(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            Log.debug("Could not remove audio socket path: " + e.getMessage());
        }
    }

    private static final class Monitor implements AutoCloseable {
        private static final int CHUNK_MILLIS = 20;
        private static final int CHUNK_BYTES = SAMPLE_RATE * CHUNK_MILLIS / 1000 * 4;
        private static final byte[] SILENCE = new byte[CHUNK_BYTES];

        private final Path path;
        private final ServerSocketChannel server;
        private final Process parec;
        private final ArrayBlockingQueue<byte[]> samples = new ArrayBlockingQueue<>(8);
        private SocketChannel connection;
        private volatile boolean closed;
        private volatile boolean paused;
        private volatile boolean captureEnded;

        Monitor(Path path, int stream, String source) throws IOException {
            this.path = path;
            server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
            try {
                server.bind(UnixDomainSocketAddress.of(path));
                parec = new ProcessBuilder("parec", "--raw", "--format=s16le", "--rate=" + SAMPLE_RATE,
                        "--channels=2", "--latency-msec=40", "--process-time-msec=20",
                        "--device=" + source, "--monitor-stream=" + stream).start();
            } catch (IOException | RuntimeException e) {
                server.close();
                delete(path);
                throw e;
            }
            Thread.ofVirtual().name("pulse-audio-errors").start(() -> {
                try (var errors = parec.errorReader()) {
                    errors.lines().forEach(line -> Log.warn("PulseAudio application capture: " + line));
                } catch (IOException ignored) { }
            });
            Thread.ofVirtual().name("pulse-audio-reader").start(this::readSamples);
            Thread.ofVirtual().name("pulse-audio-monitor").start(this::transfer);
        }

        private void readSamples() {
            try (var input = parec.getInputStream()) {
                while (!closed) {
                    byte[] chunk = input.readNBytes(CHUNK_BYTES);
                    if (chunk.length != CHUNK_BYTES) break;
                    if (paused) continue;
                    if (!samples.offer(chunk)) {
                        samples.poll();
                        samples.offer(chunk);
                    }
                }
            } catch (IOException e) {
                if (!closed) Log.debug("PulseAudio monitor stopped: " + e.getMessage());
            } finally {
                captureEnded = true;
            }
        }

        private void transfer() {
            try (SocketChannel socket = server.accept()) {
                synchronized (this) {
                    if (closed) return;
                    connection = socket;
                }
                socket.setOption(StandardSocketOptions.SO_SNDBUF, CHUNK_BYTES * 2);
                var output = Channels.newOutputStream(socket);
                long interval = TimeUnit.MILLISECONDS.toNanos(CHUNK_MILLIS);
                long nextChunk = System.nanoTime();
                boolean buffered = false;
                while (!closed && (!captureEnded || !samples.isEmpty())) {
                    if (paused) {
                        buffered = false;
                    } else {
                        // Keep FFmpeg's raw PCM clock running during temporary gaps in playback.
                        buffered = buffered || samples.size() >= 2 || captureEnded;
                        byte[] chunk = buffered ? samples.poll() : null;
                        buffered = chunk != null;
                        output.write(chunk == null ? SILENCE : chunk);
                    }
                    nextChunk = Math.max(nextChunk + interval, System.nanoTime());
                    TimeUnit.NANOSECONDS.sleep(nextChunk - System.nanoTime());
                }
            } catch (IOException e) {
                if (!closed) Log.debug("PulseAudio monitor disconnected: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                parec.destroy();
            }
        }

        @Override
        public synchronized void close() {
            if (closed) return;
            closed = true;
            parec.destroy();
            try {
                server.close();
                if (connection != null) connection.close();
            } catch (IOException e) {
                Log.debug("Could not close PulseAudio monitor: " + e.getMessage());
            }
            delete(path);
        }
    }
}
