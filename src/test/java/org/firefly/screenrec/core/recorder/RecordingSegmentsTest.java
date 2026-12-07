package org.firefly.screenrec.core.recorder;

import org.firefly.screenrec.util.PlatformUtils;
import org.firefly.screenrec.util.ProcessRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class RecordingSegmentsTest {
    @TempDir Path temporary;

    private Path bundledEngine(String command) {
        boolean windows = PlatformUtils.isWindows();
        Path binary = Path.of("ffmpeg", windows ? "win" : "linux",
                command + (windows ? ".exe" : "")).toAbsolutePath();
        assumeTrue(windows || PlatformUtils.isLinux());
        assumeTrue(Files.isExecutable(binary));
        return binary;
    }

    @ParameterizedTest
    @EnumSource(value = OutputFormat.class, names = {"MP4", "MOV", "MKV"})
    void splitAndMergePreservesVideoAndAudioPacketTiming(OutputFormat format) throws Exception {
        Path ffmpeg = bundledEngine("ffmpeg");
        Path ffprobe = bundledEngine("ffprobe");
        assertTrue(RecordingSegments.isSupported(ffmpeg));

        Path folder = Files.createDirectory(temporary.resolve("录制 100%"));
        Path output = folder.resolve("merged." + format.extension());
        var segments = new RecordingSegments(output, format);
        var command = new ArrayList<>(List.of(ffmpeg.toString(), "-hide_banner", "-loglevel", "error",
                "-f", "lavfi", "-i", "testsrc2=size=160x120:rate=24",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                "-t", "7", "-c:v", "libx264", "-g", "48", "-c:a", "aac"));
        segments.addOutput(command, 2);
        var capture = ProcessRunner.run(command, 20_000);
        assertTrue(capture.ok(), capture.stderr());
        assertEquals(4, Files.readAllLines(segments.directory().resolve("segments.csv")).size());

        assertTrue(segments.publish(ffmpeg, output, true));
        double tolerance = format == OutputFormat.MKV ? 0.0011 : 0.0001;
        assertPacketTiming(ffprobe, output, "v:0", 168, 1.0 / 24, tolerance);
        assertPacketTiming(ffprobe, output, "a:0", 330, 1024.0 / 48000, tolerance);

        if (format == OutputFormat.MP4) {
            Path last = segments.directory().resolve("part-000003.mp4");
            Files.writeString(last, "truncated");
            Path recovered = folder.resolve("recovered.mp4");
            assertFalse(segments.publish(ffmpeg, recovered, false));
            assertPacketTiming(ffprobe, recovered, "v:0", 144, 1.0 / 24, tolerance);
            assertTrue(Files.exists(last));
        }

        segments.delete();
        assertFalse(Files.exists(segments.directory()));
        assertTrue(Files.size(output) > 0);
    }

    @Test void liveCaptureKeepsTheSameProcessAcrossSegmentBoundaries() throws Exception {
        assumeTrue(PlatformUtils.isWindows() || (System.getenv("DISPLAY") != null && !PlatformUtils.isWayland()));
        Path ffmpeg = bundledEngine("ffmpeg");
        Path output = temporary.resolve("desktop.mp4");
        var profile = RecordingProfile.builder().source(CaptureSource.region(0, 0, 320, 240))
                .captureBackend(PlatformUtils.isWindows() ? CaptureBackend.DDAGrab : CaptureBackend.X11grab)
                .encoder(EncoderBackend.LIBX264).fps(24).outputFile(output).build();
        var crossed = new CountDownLatch(1);
        var saved = new CompletableFuture<Boolean>();
        var session = new RecordingSession(profile, ffmpeg, new RecordingSession.Listener() {
            @Override public void onStats(RecordingStats.Snapshot stats) {
                if (stats.durationMillis() >= 4_500) crossed.countDown();
            }

            @Override public void onFinished(Path file, java.time.Duration duration, boolean success) {
                saved.complete(success);
            }

            @Override public void onInterrupted(Path file, java.time.Duration duration) {
                saved.complete(false);
            }
        }, 2);
        try {
            assertTrue(session.start());
            long pid = session.pid();
            assertTrue(crossed.await(20, TimeUnit.SECONDS), () -> session.recentLog().toString());
            assertEquals(pid, session.pid());
            assertEquals(RecordingState.RECORDING, session.state());
            assertFalse(Files.exists(output));
            assertTrue(session.stop());
            assertTrue(saved.get(15, TimeUnit.SECONDS));
            var probe = ProcessRunner.run(List.of(bundledEngine("ffprobe").toString(), "-v", "error",
                    "-select_streams", "v:0", "-show_entries", "packet=pts_time", "-of", "csv=p=0",
                    output.toString()), 10_000);
            assertTrue(probe.ok(), probe.stderr());
            assertPacketTiming(probe.stdout(), "v:0", -1, 1.0 / 24, 0.0001);
        } finally {
            session.stopAndAwaitExit(6000);
        }
    }

    private static void assertPacketTiming(Path ffprobe, Path output, String stream,
                                           int expectedPackets, double interval, double tolerance) throws Exception {
        var probe = ProcessRunner.run(List.of(ffprobe.toString(), "-v", "error", "-select_streams", stream,
                "-show_entries", "packet=pts_time", "-of", "csv=p=0", output.toString()), 10_000);
        assertTrue(probe.ok(), probe.stderr());
        assertPacketTiming(probe.stdout(), stream, expectedPackets, interval, tolerance);
    }

    private static void assertPacketTiming(String packets, String stream, int expectedPackets,
                                           double interval, double tolerance) {
        var timestamps = packets.lines().filter(line -> !line.isBlank())
                .map(line -> line.split(",", 2)[0]).mapToDouble(Double::parseDouble).sorted().toArray();
        if (expectedPackets >= 0) assertEquals(expectedPackets, timestamps.length, stream);
        else assertTrue(timestamps.length >= 108, stream);
        for (int i = 1; i < timestamps.length; i++) {
            assertEquals(interval, timestamps[i] - timestamps[i - 1], tolerance, stream + " packet " + i);
        }
    }
}
