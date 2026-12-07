package org.firefly.screenrec;

import org.firefly.screenrec.core.AppContext;
import org.firefly.screenrec.core.recorder.RecordingProfile;
import org.firefly.screenrec.core.recorder.CaptureSource;
import org.firefly.screenrec.core.recorder.RecordingSession;
import org.firefly.screenrec.core.recorder.RecordingState;
import org.firefly.screenrec.core.settings.SettingsStore;
import org.firefly.screenrec.util.AppDataDirectories;
import org.firefly.screenrec.util.Log;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class AppContextDataMigrationTest {
    @TempDir Path temporary;

    private AppContext context() throws Exception {
        Path home = Files.createDirectory(temporary.resolve("home"));
        String originalHome = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            var constructor = AppContext.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } finally {
            System.setProperty("user.home", originalHome);
        }
    }

    @Test void switchesSettingsEngineAndLogPathsWithoutRecreatingOriginalDirectory() throws Exception {
        AppContext context = context();
        Path source = context.settingsStore().file().getParent();
        Path engine = source.resolve("ffmpeg/win/bin/ffmpeg.exe");
        Path probe = engine.resolveSibling("ffprobe.exe");
        Files.createDirectories(engine.getParent());
        Files.writeString(engine, "cached engine");
        Files.writeString(probe, "cached probe");
        Path log = source.resolve("logs/session.log");
        Files.createDirectories(log.getParent());
        Files.writeString(log, "previous log\n");
        setField(context, "ffmpegPath", engine);
        setField(context, "ffprobePath", probe);
        context.settings().setFfmpegPath(engine.toString());
        context.settings().setFfprobePath(probe.toString());
        Path recordings = temporary.resolve("recordings");
        context.settings().setOutputDirectory(recordings.toString());
        context.settings().setVideoBitrateMbps(27);
        context.settings().setLanguage("zh-CN");
        var logPath = Log.class.getDeclaredField("logFile");
        var fileLogging = Log.class.getDeclaredField("fileLogging");
        logPath.setAccessible(true);
        fileLogging.setAccessible(true);
        Object previousLog = logPath.get(null);
        boolean previousLogging = fileLogging.getBoolean(null);
        try {
            logPath.set(null, log);
            fileLogging.setBoolean(null, true);
            Path target = Files.createDirectory(temporary.resolve("new-data"));
            var progress = new java.util.ArrayList<AppDataDirectories.Progress>();
            var result = context.migrateDataDirectory(target, progress::add);
            assertNull(result.cleanupFailure());
            assertEquals(new AppDataDirectories.Progress(AppDataDirectories.Phase.COMPLETE, 1), progress.getLast());
            assertEquals(target.resolve("settings.json"), context.settingsStore().file());
            assertEquals(target.resolve("ffmpeg/win/bin/ffmpeg.exe"), context.ffmpegPath().orElseThrow());
            assertEquals(target.resolve("ffmpeg/win/bin/ffprobe.exe"), context.ffprobePath().orElseThrow());
            assertEquals(context.ffmpegPath().orElseThrow().toString(), context.settings().getFfmpegPath());
            assertEquals(recordings.toString(), context.settings().getOutputDirectory());
            assertEquals(target.resolve("logs/session.log"), Log.logFile());
            Log.info("after migration");
            assertTrue(Files.readString(Log.logFile()).contains("previous log"));
            assertTrue(Files.readString(Log.logFile()).contains("after migration"));
            context.settings().setVideoBitrateMbps(33);
            context.saveSettings();
            var loaded = new SettingsStore(context.settingsStore().file()).load();
            assertEquals(33, loaded.getVideoBitrateMbps());
            assertEquals("zh-CN", loaded.getLanguage());
            assertEquals(target, new AppDataDirectories(temporary.resolve("home")).current());
            String originalHome = System.getProperty("user.home");
            try {
                System.setProperty("user.home", temporary.resolve("home").toString());
                var startupStore = new SettingsStore();
                assertEquals(target.resolve("settings.json"), startupStore.file());
                assertEquals(33, startupStore.load().getVideoBitrateMbps());
            } finally {
                System.setProperty("user.home", originalHome);
            }
            assertFalse(Files.exists(source));
            assertFalse(context.isMigratingDataDirectory());
        } finally {
            logPath.set(null, previousLog);
            fileLogging.setBoolean(null, previousLogging);
        }
    }

    @Test void refusesToMigrateDuringRecordingOrEngineDownload() throws Exception {
        AppContext context = context();
        Path target = Files.createDirectory(temporary.resolve("new-data"));
        var session = new RecordingSession(RecordingProfile.builder()
                .source(CaptureSource.region(0, 0, 320, 240))
                .outputFile(temporary.resolve("recording.mp4")).build(), Path.of("ffmpeg"), null);
        context.setActiveSession(session);
        for (RecordingState state : RecordingState.values()) {
            setField(session, "state", state);
            String key = switch (state) {
                case RECORDING, PAUSED -> "settings.cache.busy.recording";
                case STOPPING, FINISHED, ERROR -> "settings.cache.busy.saving";
                default -> "settings.cache.busy.preparing";
            };
            assertEquals(key, context.dataDirectoryMigrationBlocker().orElseThrow());
            assertEquals(key, assertThrows(AppDataDirectories.MigrationException.class,
                    () -> context.migrateDataDirectory(target)).messageKey());
            assertFalse(context.isMigratingDataDirectory());
        }
        context.setActiveSession(null);
        var downloading = AppContext.class.getDeclaredField("downloading");
        downloading.setAccessible(true);
        ((AtomicBoolean) downloading.get(context)).set(true);
        assertEquals("settings.cache.busy.downloading", context.dataDirectoryMigrationBlocker().orElseThrow());
        assertEquals("settings.cache.busy.downloading", assertThrows(AppDataDirectories.MigrationException.class,
                () -> context.migrateDataDirectory(target)).messageKey());
        assertFalse(context.isMigratingDataDirectory());
        ((AtomicBoolean) downloading.get(context)).set(false);
        var migrating = AppContext.class.getDeclaredField("migratingData");
        migrating.setAccessible(true);
        ((AtomicBoolean) migrating.get(context)).set(true);
        assertEquals("settings.cache.busy.migrating", context.dataDirectoryMigrationBlocker().orElseThrow());
        assertEquals("settings.cache.busy.migrating", assertThrows(AppDataDirectories.MigrationException.class,
                () -> context.migrateDataDirectory(target)).messageKey());
        ((AtomicBoolean) migrating.get(context)).set(false);
        assertTrue(context.dataDirectoryMigrationBlocker().isEmpty());
        assertFalse(Files.exists(temporary.resolve("home/.screenrecorder-location")));
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
