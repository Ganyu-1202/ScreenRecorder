package org.firefly.screenrec.util;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.BasicFileAttributeView;
import java.util.Arrays;
import java.util.function.Consumer;

/** Persistent data-directory selection and verified, non-overwriting migration. */
public final class AppDataDirectories {
    private static final Object LOCK = new Object();
    private final Path home;

    public AppDataDirectories(Path home) {
        this.home = home.toAbsolutePath().normalize();
    }

    /** Serializes migration with settings and log writes. */
    public static Object lock() { return LOCK; }

    // Kept outside the data directory so the old directory can be removed entirely.
    public Path locationFile() { return home.resolve(".screenrecorder-location"); }

    public Path current() {
        synchronized (LOCK) {
            if (!Files.exists(locationFile())) return home.resolve(".screenrecorder");
            try {
                Path selected = Path.of(Files.readString(locationFile()).trim());
                if (!selected.isAbsolute()) throw new IOException("Data directory must be absolute");
                return selected.normalize();
            } catch (IOException | InvalidPathException e) {
                throw new IllegalStateException("Cannot read data-directory location: " + locationFile(), e);
            }
        }
    }

    @FunctionalInterface public interface Preparation {
        void run(Path source, Path destination) throws IOException;
    }

    public record Migration(Path directory, IOException cleanupFailure) { }

    public enum Phase { SCANNING, COPYING, VERIFYING, SWITCHING, CLEANING, ROLLING_BACK, COMPLETE }
    /** fraction is -1 while work cannot yet be measured; 1 only after full completion. */
    public record Progress(Phase phase, double fraction) { }

    public static final class MigrationException extends IOException {
        private final String messageKey;
        public MigrationException(String messageKey) {
            super(messageKey);
            this.messageKey = messageKey;
        }
        public String messageKey() { return messageKey; }
    }

    /** Copies and verifies before publishing the new location; never merges user files. */
    public Migration migrate(Path chosen, Preparation prepare, Preparation committed) throws IOException {
        return migrate(chosen, prepare, committed, progress -> {});
    }

    public Migration migrate(Path chosen, Preparation prepare, Preparation committed,
                             Consumer<Progress> listener) throws IOException {
        synchronized (LOCK) {
            var progress = new ProgressTracker(listener);
            progress.report(Phase.SCANNING, -1);
            Path source = current().toRealPath();
            Path target = chosen.toRealPath();
            if (source.equals(target)) {
                progress.report(Phase.COMPLETE, 1);
                return new Migration(source, null);
            }
            if (source.startsWith(target) || target.startsWith(source)) {
                throw new MigrationException("settings.cache.overlap");
            }
            if (!Files.isDirectory(target)) throw new MigrationException("settings.cache.notDirectory");
            try (var children = Files.list(target)) {
                if (children.findAny().isPresent()) throw new MigrationException("settings.cache.notEmpty");
            }
            try {
                progress.scan(source);
                copyVerified(source, target, progress);
                progress.report(Phase.SWITCHING, 0.9);
                prepare.run(source, target);
                writeLocation(target);
            } catch (IOException | RuntimeException e) {
                progress.report(Phase.ROLLING_BACK, -1);
                try { deleteContents(target); } catch (IOException cleanup) { e.addSuppressed(cleanup); }
                throw e;
            }
            // Runtime users switch before the old files are removed.
            committed.run(source, target);
            try {
                progress.report(Phase.CLEANING, 0.92);
                deleteContents(source, progress);
                Files.delete(source);
                progress.report(Phase.COMPLETE, 1);
                return new Migration(target, null);
            } catch (IOException e) {
                // The verified destination remains authoritative even if an external
                // process holds an old file open (notably Windows executables).
                return new Migration(target, e);
            }
        }
    }

    private void writeLocation(Path target) throws IOException {
        Files.createDirectories(home);
        Path temporary = Files.createTempFile(home, ".screenrecorder-location-", ".tmp");
        try {
            Files.writeString(temporary, target.toString());
            try {
                Files.move(temporary, locationFile(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, locationFile(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void copyVerified(Path source, Path target, ProgressTracker progress) throws IOException {
        byte[] original = new byte[1024 * 1024];
        byte[] copied = new byte[original.length];
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
                Files.createDirectories(target.resolve(source.relativize(directory)));
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                if (!attributes.isRegularFile()) throw new MigrationException("settings.cache.unsupportedFile");
                Path copy = target.resolve(source.relativize(file));
                progress.advance(Phase.COPYING, 0);
                try (var input = Files.newInputStream(file);
                     var output = Files.newOutputStream(copy, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    int count;
                    while ((count = input.read(original)) != -1) {
                        output.write(original, 0, count);
                        progress.advance(Phase.COPYING, count);
                    }
                }
                progress.advance(Phase.VERIFYING, 0);
                try (var input = Files.newInputStream(file); var output = Files.newInputStream(copy)) {
                    int count;
                    do {
                        count = input.readNBytes(original, 0, original.length);
                        int copiedCount = output.readNBytes(copied, 0, copied.length);
                        if (count != copiedCount || Arrays.mismatch(original, 0, count, copied, 0, copiedCount) != -1)
                            throw new IOException("Verification failed: " + file);
                        progress.advance(Phase.VERIFYING, count);
                    } while (count > 0);
                }
                Files.getFileAttributeView(copy, BasicFileAttributeView.class).setTimes(
                        attributes.lastModifiedTime(), attributes.lastAccessTime(), attributes.creationTime());
                if (Files.getFileStore(file).supportsFileAttributeView("posix"))
                    Files.setPosixFilePermissions(copy, Files.getPosixFilePermissions(file));
                progress.verifiedFiles++;
                progress.advance(Phase.VERIFYING, 0);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void deleteContents(Path root) throws IOException {
        deleteContents(root, null);
    }

    private static void deleteContents(Path root, ProgressTracker progress) throws IOException {
        // Never follows symbolic links or touches files outside this resolved root.
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                if (progress != null) progress.cleaned();
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
                if (failure != null) throw failure;
                if (!directory.equals(root)) Files.delete(directory);
                if (progress != null) progress.cleaned();
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static final class ProgressTracker {
        private final Consumer<Progress> listener;
        private long totalBytes, completedBytes, totalFiles, verifiedFiles, totalEntries, cleanedEntries;

        private ProgressTracker(Consumer<Progress> listener) { this.listener = listener; }

        private void report(Phase phase, double fraction) {
            listener.accept(new Progress(phase, fraction));
        }

        private void scan(Path source) throws IOException {
            Files.walkFileTree(source, new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
                    totalEntries++;
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    if (!attributes.isRegularFile()) throw new MigrationException("settings.cache.unsupportedFile");
                    totalBytes += attributes.size();
                    totalFiles++;
                    totalEntries++;
                    return FileVisitResult.CONTINUE;
                }
            });
        }

        private void advance(Phase phase, long bytes) {
            completedBytes += bytes;
            double fraction = totalBytes == 0 ? (double) verifiedFiles / Math.max(1, totalFiles)
                    : completedBytes / (2.0 * totalBytes);
            report(phase, Math.min(0.9, 0.9 * fraction));
        }

        private void cleaned() {
            cleanedEntries++;
            report(Phase.CLEANING, Math.min(0.99, 0.92 + 0.07 * cleanedEntries / Math.max(1.0, totalEntries)));
        }
    }

    public static Path relocated(Path path, Path source, Path destination) {
        if (path == null) return null;
        Path absolute = path.toAbsolutePath().normalize();
        return absolute.startsWith(source) ? destination.resolve(source.relativize(absolute)) : path;
    }
}
