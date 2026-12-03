package org.firefly.screenrec.core.recorder;

import org.firefly.screenrec.util.Log;
import org.firefly.screenrec.util.PlatformUtils;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

/** Extracts a fat JAR's platform engine and its companion files. */
final class EmbeddedFfmpeg {
    private static final Set<String> POSIX_EXECUTABLES = Set.of("ffmpeg", "ffprobe", "portal-capture", "tray-indicator", "x11-windows");

    private EmbeddedFfmpeg() { }

    static Path cacheDirectory() {
        return PlatformUtils.appDataDir().resolve("embedded-ffmpeg");
    }

    static synchronized Optional<Path> find(String executable) {
        String platform = PlatformUtils.platformKey();
        if ("aarch64".equals(System.getProperty("os.arch")) && (PlatformUtils.isLinux() || PlatformUtils.isMac())) {
            platform += "-aarch64";
        }
        String prefix = "embedded-ffmpeg/" + platform + "/";
        try {
            Path source = Path.of(EmbeddedFfmpeg.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (!Files.isRegularFile(source)) return Optional.empty();
            try (var jar = new JarFile(source.toFile())) {
                if (jar.getJarEntry(prefix + executable) == null) return Optional.empty();
                var entries = jar.stream().filter(entry -> !entry.isDirectory() && entry.getName().startsWith(prefix))
                        .sorted(Comparator.comparing(JarEntry::getName)).toList();
                var digest = MessageDigest.getInstance("SHA-256");
                for (JarEntry entry : entries) {
                    digest.update((entry.getName() + ':' + entry.getSize() + ':' + entry.getCrc() + '\n')
                            .getBytes(StandardCharsets.UTF_8));
                }
                Path cache = cacheDirectory().resolve(platform);
                Files.createDirectories(cache);
                Path engine = cache.resolve(HexFormat.of().formatHex(digest.digest(), 0, 16));
                try (var lockFile = FileChannel.open(cache.resolve("extract.lock"), CREATE, WRITE);
                     var lock = lockFile.lock()) {
                    for (JarEntry entry : entries) {
                        String name = entry.getName().substring(prefix.length());
                        Path target = engine.resolve(name).normalize();
                        if (!target.startsWith(engine)) throw new IOException("Invalid engine resource: " + name);
                        extract(jar, entry, target, POSIX_EXECUTABLES.contains(name) && !PlatformUtils.isWindows());
                    }
                }
                return Optional.of(engine.resolve(executable));
            }
        } catch (Exception e) {
            Log.warn("Could not extract the embedded FFmpeg engine: " + e.getMessage());
            return Optional.empty();
        }
    }

    private static void extract(JarFile jar, JarEntry entry, Path target, boolean executable) throws IOException {
        if (Files.isRegularFile(target) && Files.size(target) == entry.getSize()
                && (!executable || Files.isExecutable(target))) return;

        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), ".unpacking-", ".tmp");
        try (var input = jar.getInputStream(entry)) {
            Files.copy(input, temporary, REPLACE_EXISTING);
            if (executable && !temporary.toFile().setExecutable(true, true)) {
                throw new IOException("Could not make " + target.getFileName() + " executable");
            }
            try {
                Files.move(temporary, target, ATOMIC_MOVE, REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, target, REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
