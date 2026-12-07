package org.firefly.screenrec;

import org.firefly.screenrec.util.AppDataDirectories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class AppDataDirectoriesTest {
    @TempDir Path temporary;

    private AppDataDirectories directories() throws IOException {
        Path home = Files.createDirectory(temporary.resolve("home"));
        var directories = new AppDataDirectories(home);
        Path source = Files.createDirectory(directories.current());
        Files.writeString(source.resolve("settings.json"), "original settings");
        return directories;
    }

    @Test void movesEverythingCleansSourceAndRestoresLocationOnNextStartup() throws Exception {
        var directories = directories();
        Path source = directories.current();
        Map<String, String> files = Map.of("settings.json", "original settings", "logs/session.log", "existing logs",
                "ffmpeg/win/bin/ffmpeg.exe", "engine bytes", "embedded-ffmpeg/win/hash/ffprobe.exe", "probe bytes",
                "encoder-cache.properties", "cache", "settings.json.corrupt-old", "backup");
        for (var entry : files.entrySet()) {
            Path path = source.resolve(entry.getKey());
            Files.createDirectories(path.getParent());
            Files.writeString(path, entry.getValue());
        }
        Files.createDirectories(source.resolve("empty/nested"));
        Path target = Files.createDirectory(temporary.resolve("新缓存目录"));
        var committed = new AtomicBoolean();
        var result = directories.migrate(target, (old, next) -> assertTrue(Files.exists(old)), (old, next) -> {
            assertEquals(next, directories.current());
            assertTrue(Files.exists(old));
            committed.set(true);
        });
        assertNull(result.cleanupFailure());
        assertTrue(committed.get());
        assertFalse(Files.exists(source));
        for (var entry : files.entrySet()) assertEquals(entry.getValue(), Files.readString(target.resolve(entry.getKey())));
        assertTrue(Files.isDirectory(target.resolve("empty/nested")));
        assertEquals(target.toRealPath(), new AppDataDirectories(temporary.resolve("home")).current());
        Path third = Files.createDirectory(temporary.resolve("third"));
        assertNull(directories.migrate(third, (old, next) -> {}, (old, next) -> {}).cleanupFailure());
        assertFalse(Files.exists(target));
        assertEquals(third, directories.current());
        assertEquals("original settings", Files.readString(third.resolve("settings.json")));
    }

    @Test void rejectsNonemptyAndOverlappingTargetsWithoutChangingFiles() throws Exception {
        var directories = directories();
        Path source = directories.current();
        Path nonempty = Files.createDirectory(temporary.resolve("nonempty"));
        Files.writeString(nonempty.resolve("keep.txt"), "user file");
        for (Path target : new Path[]{nonempty, source.getParent(), Files.createDirectory(source.resolve("child"))}) {
            assertThrows(AppDataDirectories.MigrationException.class,
                    () -> directories.migrate(target, (old, next) -> {}, (old, next) -> {}));
        }
        assertEquals("user file", Files.readString(nonempty.resolve("keep.txt")));
        assertEquals("original settings", Files.readString(source.resolve("settings.json")));
        assertFalse(Files.exists(directories.locationFile()));
    }

    @Test void sameDirectoryIsANoop() throws Exception {
        var directories = directories();
        Path source = directories.current();
        var result = directories.migrate(source.resolve("."), (old, next) -> fail(), (old, next) -> fail());
        assertNull(result.cleanupFailure());
        assertTrue(Files.exists(source.resolve("settings.json")));
        assertFalse(Files.exists(directories.locationFile()));
    }

    @Test void preparationFailureLeavesSourceAndLocationUntouched() throws Exception {
        var directories = directories();
        Path source = directories.current();
        Path target = Files.createDirectory(temporary.resolve("target"));
        assertThrows(IOException.class, () -> directories.migrate(target, (old, next) -> {
            Files.writeString(next.resolve("settings.json"), "modified copy");
            throw new IOException("injected write failure");
        }, (old, next) -> fail()));
        assertEquals("original settings", Files.readString(source.resolve("settings.json")));
        assertFalse(Files.exists(directories.locationFile()));
        try (var files = Files.list(target)) { assertEquals(0, files.count()); }
    }

    @Test void pointerWriteFailureKeepsOriginalData() throws Exception {
        var directories = directories();
        Path source = directories.current();
        Path target = Files.createDirectory(temporary.resolve("target"));
        assertThrows(IOException.class, () -> directories.migrate(target, (old, next) -> {
            Files.createDirectory(directories.locationFile());
            Files.writeString(directories.locationFile().resolve("block"), "prevent replacement");
        }, (old, next) -> fail()));
        assertEquals("original settings", Files.readString(source.resolve("settings.json")));
        try (var files = Files.list(target)) { assertEquals(0, files.count()); }
    }

    @Test void cleanupFailureKeepsVerifiedNewDirectoryActive() throws Exception {
        var directories = directories();
        Path source = directories.current();
        Path target = Files.createDirectory(temporary.resolve("target"));
        var progress = new ArrayList<AppDataDirectories.Progress>();
        var result = directories.migrate(target, (old, next) -> {}, (old, next) -> {
            // Simulate the old directory becoming unavailable after commit.
            Files.move(old, old.resolveSibling("externally-moved"));
        }, progress::add);
        assertNotNull(result.cleanupFailure());
        assertTrue(progress.stream().noneMatch(p -> p.phase() == AppDataDirectories.Phase.COMPLETE || p.fraction() == 1));
        assertEquals(target, directories.current());
        assertEquals("original settings", Files.readString(target.resolve("settings.json")));
    }

    @Test void reportsIncrementalByteProgressForCopyVerificationAndCleanup() throws Exception {
        var directories = directories();
        Path source = directories.current();
        byte[] data = new byte[4 * 1024 * 1024 + 11];
        new java.util.Random(42).nextBytes(data);
        Files.write(source.resolve("large-cache.bin"), data);
        Files.createDirectory(source.resolve("empty"));
        Path target = Files.createDirectory(temporary.resolve("target"));
        var events = new ArrayList<AppDataDirectories.Progress>();
        directories.migrate(target, (old, next) -> {
            assertEquals(AppDataDirectories.Phase.SWITCHING, events.getLast().phase());
            assertTrue(events.getLast().fraction() < 1);
        }, (old, next) -> {}, events::add);
        assertEquals(new AppDataDirectories.Progress(AppDataDirectories.Phase.SCANNING, -1), events.getFirst());
        assertEquals(new AppDataDirectories.Progress(AppDataDirectories.Phase.COMPLETE, 1), events.getLast());
        assertTrue(events.stream().filter(p -> p.phase() == AppDataDirectories.Phase.COPYING && p.fraction() > 0).count() >= 5);
        assertTrue(events.stream().filter(p -> p.phase() == AppDataDirectories.Phase.VERIFYING && p.fraction() > 0).count() >= 5);
        assertTrue(events.stream().anyMatch(p -> p.phase() == AppDataDirectories.Phase.CLEANING));
        double previous = 0;
        for (var event : events) {
            if (event.fraction() < 0) continue;
            assertTrue(event.fraction() >= previous && event.fraction() <= 1, event.toString());
            if (event.phase() != AppDataDirectories.Phase.COMPLETE) assertTrue(event.fraction() < 1);
            previous = event.fraction();
        }
        assertArrayEquals(data, Files.readAllBytes(target.resolve("large-cache.bin")));
        assertFalse(Files.exists(source));
    }

    @Test void emptyDirectoryMigrationStillCompletes() throws Exception {
        Path home = Files.createDirectory(temporary.resolve("home"));
        var directories = new AppDataDirectories(home);
        Path source = Files.createDirectories(directories.current());
        Files.createDirectories(source.resolve("empty/nested"));
        Path target = Files.createDirectory(temporary.resolve("target"));
        var events = new ArrayList<AppDataDirectories.Progress>();
        directories.migrate(target, (old, next) -> {}, (old, next) -> {}, events::add);
        assertEquals(new AppDataDirectories.Progress(AppDataDirectories.Phase.COMPLETE, 1), events.getLast());
        assertTrue(events.stream().noneMatch(p -> Double.isNaN(p.fraction())));
        assertFalse(Files.exists(source));
    }

    @Test void relocatesOnlyPathsInsideOldDirectory() {
        Path source = temporary.resolve("old");
        Path target = temporary.resolve("new");
        assertEquals(target.resolve("ffmpeg/ffmpeg.exe"),
                AppDataDirectories.relocated(source.resolve("ffmpeg/ffmpeg.exe"), source, target));
        Path external = temporary.resolve("old-other/ffmpeg.exe");
        assertEquals(external, AppDataDirectories.relocated(external, source, target));
        assertNull(AppDataDirectories.relocated(null, source, target));
    }
}
