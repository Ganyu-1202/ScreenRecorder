package org.firefly.screenrec;

import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Labeled;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.control.skin.ComboBoxListViewSkin;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.stage.Window;
import org.firefly.screenrec.core.AppContext;
import org.firefly.screenrec.core.i18n.Lang;
import org.firefly.screenrec.core.recorder.*;
import org.firefly.screenrec.ui.MainWindow;
import org.firefly.screenrec.ui.RecordingController;
import org.firefly.screenrec.ui.i18n.I18n;
import org.firefly.screenrec.ui.theme.ThemeManager;
import org.firefly.screenrec.ui.views.RecordView;
import org.firefly.screenrec.ui.views.SettingsView;
import org.firefly.screenrec.ui.components.DataMigrationProgressWindow;
import org.firefly.screenrec.util.AppDataDirectories;
import org.firefly.screenrec.util.FxScheduler;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
class RecordingUiTest {
    @TempDir static Path temporary;
    private static AppContext context;
    private MainWindow window;
    private RecordView view;
    private Lang originalLanguage;

    @BeforeAll static void setup() throws Exception {
        var ready = new CountDownLatch(1);
        try { Platform.startup(ready::countDown); }
        catch (IllegalStateException running) { Platform.runLater(ready::countDown); }
        assertTrue(ready.await(10, TimeUnit.SECONDS));
        Platform.setImplicitExit(false);
        var constructor = AppContext.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        String originalHome = System.getProperty("user.home");
        try {
            System.setProperty("user.home", temporary.toString());
            context = constructor.newInstance();
        } finally {
            System.setProperty("user.home", originalHome);
        }
        var encoders = AppContext.class.getDeclaredField("usableEncoders");
        encoders.setAccessible(true);
        encoders.set(context, List.of(EncoderBackend.LIBX264));
    }

    @BeforeEach void showWindow() throws Exception {
        fx(() -> {
            originalLanguage = I18n.language();
            context.settings().setVideoBitrateMbps(17);
            window = new MainWindow(context, new RecordingController(context), new ThemeManager("light"), null);
            window.show();
            view = field(window, "recordView", RecordView.class);
            return null;
        });
    }

    @AfterEach void closeWindow() throws Exception {
        fx(() -> {
            context.setActiveSession(null);
            I18n.setLanguage(originalLanguage);
            if (window != null) { window.dispose(); window.stage().hide(); }
            return null;
        });
    }

    @Test void customBitratesNeverBecomeMenuItems() throws Exception {
        ComboBox<Integer> picker = fx(() -> {
            @SuppressWarnings("unchecked")
            var found = (ComboBox<Integer>) view.lookupAll(".combo-box").stream()
                    .filter(node -> ((ComboBox<?>) node).getItems().contains(-1)).findFirst().orElseThrow();
            assertEquals(17, found.getValue());
            assertEquals("17 Mbps", displayedText(found));
            return found;
        });
        List<Integer> presets = List.of(0, 1, 2, 4, 6, 8, 10, 15, 20, 30, 50, 100, 150, 200, -1);
        assertEquals(presets, fx(() -> List.copyOf(picker.getItems())));
        for (int bitrate : new int[]{23, 27}) {
            fx(() -> { selectCustom(picker); return null; });
            fx(() -> {
                DialogPane pane = dialog();
                TextField editor = (TextField) pane.lookup(".text-field");
                Button ok = (Button) pane.lookupButton(ButtonType.OK);
                editor.setText("201");
                assertTrue(ok.isDisabled());
                editor.setText(String.valueOf(bitrate));
                assertFalse(ok.isDisabled());
                ok.fire();
                return null;
            });
            fx(() -> null); // Let showAndWait return and commit the value.
            fx(() -> {
                assertEquals(bitrate, picker.getValue());
                assertEquals(bitrate + " Mbps", displayedText(picker));
                assertEquals(bitrate, context.settings().getVideoBitrateMbps());
                assertEquals(presets, picker.getItems());
                picker.show();
                picker.hide();
                assertEquals(bitrate + " Mbps", displayedText(picker));
                return null;
            });
        }
        fx(() -> { selectCustom(picker); return null; });
        fx(() -> { ((Button) dialog().lookupButton(ButtonType.CANCEL)).fire(); return null; });
        fx(() -> null);
        fx(() -> {
            assertEquals(27, picker.getValue());
            assertEquals("27 Mbps", displayedText(picker));
            assertEquals(27, context.settings().getVideoBitrateMbps());
            assertEquals(presets, picker.getItems());
            window.reloadViews();
            window.stage().getScene().getRoot().applyCss();
            window.stage().getScene().getRoot().layout();
            RecordView restored = field(window, "recordView", RecordView.class);
            var reloaded = (ComboBox<?>) restored.lookupAll(".combo-box").stream()
                    .filter(node -> ((ComboBox<?>) node).getItems().contains(-1)).findFirst().orElseThrow();
            assertEquals(27, reloaded.getValue());
            assertEquals("27 Mbps", displayedText(reloaded));
            assertEquals(presets, reloaded.getItems());
            return null;
        });
    }

    @Test void cacheDirectoryButtonIsAdjacentToOpenDataAndLocalized() throws Exception {
        fx(() -> {
            for (Lang language : Lang.values()) {
                I18n.setLanguage(language);
                var settings = new SettingsView(context, new ThemeManager("light"), message -> {});
                window.stage().getScene().setRoot(new javafx.scene.layout.StackPane(settings));
                settings.applyCss();
                var buttons = settings.lookupAll(".button").stream().filter(Button.class::isInstance)
                        .map(Button.class::cast).toList();
                Button open = buttons.stream().filter(b -> b.getText().equals(I18n.t("settings.engine.openData")))
                        .findFirst().orElseThrow();
                Button change = buttons.stream().filter(b -> b.getText().equals(language == Lang.EN
                        ? "Change cache folder" : "更改缓存目录")).findFirst().orElseThrow();
                assertSame(open.getParent(), change.getParent());
                assertEquals(List.of(open, change), open.getParent().getChildrenUnmodifiable());
                assertNotNull(change.getOnAction());
            }
            var migratingField = AppContext.class.getDeclaredField("migratingData");
            migratingField.setAccessible(true);
            var migrating = (java.util.concurrent.atomic.AtomicBoolean) migratingField.get(context);
            try {
                migrating.set(true);
                window.stage().fireEvent(new javafx.stage.WindowEvent(window.stage(),
                        javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST));
                assertTrue(window.stage().isShowing(), "Migration must not be interrupted by closing the window");
            } finally {
                migrating.set(false);
            }
            return null;
        });
    }

    @Test void mainButtonStopsAndFinalizesRealRecordingWithoutTopBanner() throws Exception {
        Path output = temporary.resolve("button-stop.mp4");
        var captured = new CountDownLatch(1);
        var finished = new CompletableFuture<Boolean>();
        var profile = RecordingProfile.builder().source(CaptureSource.region(0, 0, 320, 240))
                .captureBackend(CaptureBackend.GDIgrab).encoder(EncoderBackend.LIBX264)
                .fps(15).outputFile(output).build();
        var session = new RecordingSession(profile, context.ffmpegPath().orElseThrow(), new RecordingSession.Listener() {
            @Override public void onStats(RecordingStats.Snapshot stats) {
                if (stats.frame() > 0) captured.countDown();
            }
            @Override public void onFinished(Path file, java.time.Duration duration, boolean success) {
                FxScheduler.run(() -> {
                    context.setActiveSession(null);
                    window.updateRecordingState(false);
                    finished.complete(success);
                });
            }
        });
        try {
            assertTrue(session.start());
            assertTrue(captured.await(15, TimeUnit.SECONDS), "FFmpeg must produce frames before stopping");
            fx(() -> {
                context.setActiveSession(session);
                window.updateRecordingState(true);
                BorderPane shell = field(window, "shell", BorderPane.class);
                assertNull(shell.getTop());
                Button button = field(view, "recordButton", Button.class);
                assertFalse(button.isDisabled());
                assertEquals(I18n.t("record.stopAndSave"), button.getText());
                for (Lang language : Lang.values()) {
                    I18n.setLanguage(language);
                    window.reloadViews();
                    view = field(window, "recordView", RecordView.class);
                    assertEquals(language == Lang.EN ? "Stop and save" : "停止并保存",
                            field(view, "recordButton", Button.class).getText());
                }
                button = field(view, "recordButton", Button.class);
                assertEquals(I18n.t("record.stopAndSave"), button.getText());
                button.fire();
                assertTrue(button.isDisabled());
                assertEquals(I18n.t("record.saving"), button.getText());
                return null;
            });
            assertTrue(finished.get(15, TimeUnit.SECONDS));
            assertTrue(Files.size(output) > 0);
            var probe = new ProcessBuilder(context.ffprobePath().orElseThrow().toString(), "-v", "error",
                    "-select_streams", "v:0", "-show_entries", "stream=codec_name", "-of", "csv=p=0", output.toString())
                    .redirectErrorStream(true).start();
            assertTrue(probe.waitFor(10, TimeUnit.SECONDS));
            assertEquals(0, probe.exitValue());
            assertEquals("h264", new String(probe.getInputStream().readAllBytes()).trim());
            fx(() -> {
                Button button = field(view, "recordButton", Button.class);
                assertFalse(button.isDisabled());
                assertEquals(I18n.t("record.start"), button.getText());
                return null;
            });
        } finally {
            session.stopAndAwaitExit(6000);
        }
    }

    @Test void unexpectedCleanExitPreservesTheVideoAndReportsInterruption() throws Exception {
        Path output = temporary.resolve("interrupted.mp4");
        var captured = new CountDownLatch(1);
        var interrupted = new CompletableFuture<Path>();
        var profile = RecordingProfile.builder().source(CaptureSource.region(0, 0, 320, 240))
                .captureBackend(CaptureBackend.GDIgrab).encoder(EncoderBackend.LIBX264)
                .fps(15).outputFile(output).build();
        var session = new RecordingSession(profile, context.ffmpegPath().orElseThrow(), new RecordingSession.Listener() {
            @Override public void onStats(RecordingStats.Snapshot stats) {
                if (stats.frame() > 0) captured.countDown();
            }
            @Override public void onInterrupted(Path file, java.time.Duration duration) {
                interrupted.complete(file);
            }
            @Override public void onFinished(Path file, java.time.Duration duration, boolean success) {
                interrupted.completeExceptionally(new AssertionError("Expected an interruption"));
            }
        });
        try {
            assertTrue(session.start());
            assertTrue(captured.await(15, TimeUnit.SECONDS));
            // Finalize FFmpeg directly, without asking RecordingSession to stop.
            var handle = field(session, "handle", org.firefly.screenrec.util.ProcessRunner.Handle.class);
            assertTrue(handle.writeLine("q"));
            assertEquals(output, interrupted.get(15, TimeUnit.SECONDS));
            assertEquals(RecordingState.FINISHED, session.state());
            var probe = org.firefly.screenrec.util.ProcessRunner.run(List.of(
                    context.ffprobePath().orElseThrow().toString(), "-v", "error",
                    "-select_streams", "v:0", "-show_entries", "stream=codec_name",
                    "-of", "csv=p=0", output.toString()), 10000);
            assertTrue(probe.ok(), probe.stderr());
            assertEquals("h264", probe.stdout().strip());
        } finally {
            session.stopAndAwaitExit(6000);
        }
    }

    @Test void migrationProgressShowsLocalizedPhasesAndPercentageWithOwnerDisabled() throws Exception {
        fx(() -> {
            var ownerRoot = window.stage().getScene().getRoot();
            ownerRoot.setDisable(true);
            try {
                for (Lang language : Lang.values()) {
                    I18n.setLanguage(language);
                    var progress = new DataMigrationProgressWindow(window.stage(), new ThemeManager("light"));
                    try {
                        progress.show();
                        var stage = field(progress, "stage", javafx.stage.Stage.class);
                        var bar = field(progress, "bar", javafx.scene.control.ProgressBar.class);
                        var phase = field(progress, "phase", javafx.scene.control.Label.class);
                        var percentage = field(progress, "percentage", javafx.scene.control.Label.class);
                        assertEquals(javafx.stage.Modality.WINDOW_MODAL, stage.getModality());
                        assertEquals(-1, bar.getProgress());
                        assertFalse(bar.isDisabled());
                        assertEquals(language == Lang.EN ? "Scanning files…" : "正在统计文件…", phase.getText());
                        progress.update(new AppDataDirectories.Progress(AppDataDirectories.Phase.COPYING, 0.375));
                        assertEquals(0.375, bar.getProgress());
                        assertEquals("37%", percentage.getText());
                        assertEquals(language == Lang.EN ? "Copying files…" : "正在复制文件…", phase.getText());
                        stage.fireEvent(new javafx.stage.WindowEvent(stage, javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST));
                        assertTrue(stage.isShowing());
                        progress.update(new AppDataDirectories.Progress(AppDataDirectories.Phase.VERIFYING, 0.75));
                        assertEquals("75%", percentage.getText());
                        assertEquals(I18n.t("settings.cache.progress.verifying"), phase.getText());
                        progress.update(new AppDataDirectories.Progress(AppDataDirectories.Phase.COMPLETE, 1));
                        assertEquals("100%", percentage.getText());
                    } finally {
                        progress.close();
                    }
                }
            } finally {
                ownerRoot.setDisable(false);
            }
            return null;
        });
    }

    @Test void cacheChangeExplainsFfmpegDownloadInBothLanguages() throws Exception {
        fx(() -> {
            var downloadingField = AppContext.class.getDeclaredField("downloading");
            downloadingField.setAccessible(true);
            var downloading = (java.util.concurrent.atomic.AtomicBoolean) downloadingField.get(context);
            try {
                downloading.set(true);
                for (Lang language : Lang.values()) {
                    I18n.setLanguage(language);
                    var notification = new java.util.concurrent.atomic.AtomicReference<String>();
                    var settings = new SettingsView(context, new ThemeManager("light"), notification::set);
                    window.stage().getScene().setRoot(new javafx.scene.layout.StackPane(settings));
                    settings.applyCss();
                    Button change = settings.lookupAll(".button").stream().filter(Button.class::isInstance)
                            .map(Button.class::cast).filter(b -> b.getText().equals(I18n.t("settings.cache.change")))
                            .findFirst().orElseThrow();
                    change.fire();
                    assertEquals(I18n.t("settings.cache.busy.downloading"), notification.get());
                    assertTrue(notification.get().contains("FFmpeg"));
                    assertTrue(notification.get().contains(language == Lang.EN ? "network errors" : "自动重试"));
                }
            } finally {
                downloading.set(false);
            }
            return null;
        });
    }

    private static DialogPane dialog() {
        return Window.getWindows().stream().filter(Window::isShowing)
                .map(w -> w.getScene().getRoot()).filter(DialogPane.class::isInstance)
                .map(DialogPane.class::cast).findFirst().orElseThrow();
    }

    private static String displayedText(ComboBox<?> picker) {
        picker.applyCss();
        return picker.getChildrenUnmodifiable().stream().filter(Labeled.class::isInstance)
                .map(Labeled.class::cast).findFirst().orElseThrow().getText();
    }

    private static void selectCustom(ComboBox<Integer> picker) {
        picker.show();
        ListView<?> popup = (ListView<?>) ((ComboBoxListViewSkin<?>) picker.getSkin()).getPopupContent();
        popup.getSelectionModel().selectLast();
        popup.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, false, false, false));
    }

    private static <T> T field(Object target, String name, Class<T> type) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(target));
    }

    private static <T> T fx(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(30, TimeUnit.SECONDS);
    }
}
