package org.firefly.screenrec.ui.components;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.firefly.screenrec.ui.i18n.I18n;
import org.firefly.screenrec.ui.theme.AppIcons;
import org.firefly.screenrec.ui.theme.ThemeManager;
import org.firefly.screenrec.util.AppDataDirectories;

import java.util.Locale;

/** An active, modal progress view while the main window is disabled for migration. */
public final class DataMigrationProgressWindow {
    private final Stage stage = new Stage();
    private final ProgressBar bar = new ProgressBar(-1);
    private final Label phase = UiFactory.secondary("");
    private final Label percentage = UiFactory.secondary("");

    public DataMigrationProgressWindow(Window owner, ThemeManager themeManager) {
        stage.initOwner(owner);
        stage.initModality(Modality.WINDOW_MODAL);
        stage.setTitle(I18n.t("settings.cache.moving"));
        stage.setResizable(false);
        stage.setOnCloseRequest(event -> event.consume());
        AppIcons.applyWindowIcons(stage);
        phase.setWrapText(true);
        percentage.setMinWidth(48);
        percentage.setAlignment(Pos.CENTER_RIGHT);
        bar.setMaxWidth(Double.MAX_VALUE);
        bar.setAccessibleText(I18n.t("settings.cache.moving"));
        HBox labels = new HBox(12, phase, UiFactory.hSpacer(), percentage);
        labels.setAlignment(Pos.CENTER_LEFT);
        VBox root = new VBox(14, labels, bar);
        root.setPadding(new Insets(24));
        root.getStyleClass().add("app-root");
        Scene scene = new Scene(root, 440, 110);
        themeManager.applyCurrent(scene);
        stage.setScene(scene);
        update(new AppDataDirectories.Progress(AppDataDirectories.Phase.SCANNING, -1));
    }

    public void update(AppDataDirectories.Progress progress) {
        phase.setText(I18n.t("settings.cache.progress." + progress.phase().name().toLowerCase(Locale.ROOT)));
        bar.setProgress(progress.fraction());
        percentage.setText(progress.fraction() < 0 ? "" : (int) Math.floor(progress.fraction() * 100) + "%");
    }

    public void show() { stage.show(); }
    public void close() { stage.hide(); }
}
