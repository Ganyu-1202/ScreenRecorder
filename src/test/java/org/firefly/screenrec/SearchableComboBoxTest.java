package org.firefly.screenrec;

import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.event.Event;
import javafx.scene.Scene;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.control.skin.ComboBoxListViewSkin;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.firefly.screenrec.ui.components.SearchableComboBox;
import org.firefly.screenrec.ui.theme.ThemeManager;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class SearchableComboBoxTest {
    @Test
    void popupFiltersWithoutChangingSelectionUntilCommit() throws Exception {
        var test = new FutureTask<Void>(() -> {
            Platform.setImplicitExit(false);
            var picker = new SearchableComboBox<String>("搜索程序名", "没有匹配的程序");
            var programs = List.of("chrome.exe (PID 15)", "Firefox (PID 42)", "音乐播放器 (PID 43)");
            picker.getItems().setAll(programs);
            picker.setValue(programs.getFirst());
            var root = new StackPane(picker);
            var stage = new Stage();
            stage.setScene(new Scene(root, 300, 90));
            var theme = new ThemeManager("dark");
            theme.applyCurrent(stage.getScene());
            try {
                stage.show();
                picker.requestFocus();
                picker.show();
                var popup = (Region) ((ComboBoxListViewSkin<?>) picker.getSkin()).getPopupContent();
                var search = (TextField) popup.lookup(".text-field");
                var results = (ListView<?>) popup.lookup(".list-view");
                assertSame(search, popup.getScene().getFocusOwner());
                assertEquals(Color.web("#161a22"), popup.getBackground().getFills().getFirst().getFill());

                search.setText("  FiRe ");
                assertEquals(List.of(programs.get(1)), results.getItems());
                assertEquals(programs.getFirst(), picker.getValue());
                search.setText("不存在");
                assertTrue(results.getItems().isEmpty());
                search.fireEvent(new ActionEvent());
                assertTrue(picker.isShowing());
                search.setText("播放器");
                assertEquals(List.of(programs.getLast()), results.getItems());
                Event.fireEvent(search, key(KeyCode.ESCAPE));
                assertFalse(picker.isShowing());
                assertEquals(programs.getFirst(), picker.getValue());

                theme.apply(stage.getScene(), ThemeManager.Theme.LIGHT);
                picker.show();
                popup.applyCss();
                assertEquals(Color.WHITE, popup.getBackground().getFills().getFirst().getFill());
                assertEquals("", search.getText());
                assertEquals(programs, results.getItems());
                search.setText("fox");
                Event.fireEvent(search, key(KeyCode.DOWN));
                assertSame(results, popup.getScene().getFocusOwner());
                Event.fireEvent(results, key(KeyCode.ENTER));
                assertEquals(programs.get(1), picker.getValue());
                assertFalse(picker.isShowing());
                assertEquals(programs, picker.getItems());
            } finally {
                stage.close();
            }
            return null;
        });
        try { Platform.startup(test); }
        catch (IllegalStateException alreadyStarted) { Platform.runLater(test); }
        test.get(15, TimeUnit.SECONDS);
    }

    private static KeyEvent key(KeyCode code) {
        return new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, false, false, false);
    }
}
