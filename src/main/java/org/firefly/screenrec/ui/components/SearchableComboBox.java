package org.firefly.screenrec.ui.components;

import javafx.beans.property.SimpleListProperty;
import javafx.collections.transformation.FilteredList;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.control.skin.ComboBoxListViewSkin;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.VBox;

import java.util.Locale;

/** A combo box with an independent search field in its popup. */
public final class SearchableComboBox<T> extends ComboBox<T> {
    private final String searchPrompt;
    private final String noMatches;

    public SearchableComboBox(String searchPrompt, String noMatches) {
        this.searchPrompt = searchPrompt;
        this.noMatches = noMatches;
    }

    @Override
    protected ComboBoxListViewSkin<T> createDefaultSkin() {
        return new SearchSkin();
    }

    private final class SearchSkin extends ComboBoxListViewSkin<T> {
        private VBox popup;
        private TextField search;
        private ListView<T> results;

        SearchSkin() {
            super(SearchableComboBox.this);
        }

        @Override
        public Node getPopupContent() {
            if (popup != null) return popup;

            var items = new SimpleListProperty<T>();
            items.bind(itemsProperty());
            var matches = new FilteredList<>(items);
            search = new TextField();
            search.setPromptText(searchPrompt);
            search.setAccessibleText(searchPrompt);
            search.textProperty().addListener((obs, old, text) -> {
                String query = text.strip().toLowerCase(Locale.ROOT);
                matches.setPredicate(item -> query.isEmpty() || label(item).toLowerCase(Locale.ROOT).contains(query));
                results.getSelectionModel().clearSelection();
                if (!matches.isEmpty()) results.scrollTo(0);
            });
            search.setOnAction(event -> {
                T item = results.getSelectionModel().getSelectedItem();
                if (item == null && !matches.isEmpty()) item = matches.getFirst();
                choose(item);
            });
            search.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
                if (event.getCode() == KeyCode.DOWN && !matches.isEmpty()) {
                    if (results.getSelectionModel().isEmpty()) results.getSelectionModel().selectFirst();
                    results.requestFocus();
                    event.consume();
                }
            });

            results = new ListView<>(matches);
            results.setPlaceholder(UiFactory.caption(noMatches));
            results.setFixedCellSize(32);
            results.setPrefHeight(224);
            results.setCellFactory(list -> {
                var cell = new ListCell<T>() {
                    @Override
                    protected void updateItem(T item, boolean empty) {
                        super.updateItem(item, empty);
                        setText(empty ? null : label(item));
                    }
                };
                cell.setOnMouseClicked(event -> {
                    if (!cell.isEmpty() && event.getButton() == MouseButton.PRIMARY) {
                        choose(cell.getItem());
                        event.consume();
                    }
                });
                return cell;
            });
            results.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
                if (event.getCode() == KeyCode.ENTER) {
                    choose(results.getSelectionModel().getSelectedItem());
                    event.consume();
                }
            });

            popup = new VBox(4, search, results);
            popup.getStyleClass().addAll("root", "searchable-combo-popup");
            popup.addEventHandler(MouseEvent.MOUSE_CLICKED, Event::consume);
            popup.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
                if (event.getCode() == KeyCode.ESCAPE) {
                    SearchableComboBox.this.hide();
                    event.consume();
                }
            });
            return popup;
        }

        @Override
        public void show() {
            getPopupContent();
            search.clear();
            results.getSelectionModel().clearSelection();
            int index = getItems().indexOf(getValue());
            if (index >= 0) {
                results.getSelectionModel().select(index);
                results.scrollTo(index);
            } else if (!getItems().isEmpty()) {
                results.scrollTo(0);
            }
            popup.setPrefWidth(Math.max(getWidth(), 220));
            super.show();
            search.requestFocus();
        }

        private String label(T item) {
            return getConverter().toString(item);
        }

        private void choose(T item) {
            if (item != null) {
                getSelectionModel().select(item);
                SearchableComboBox.this.hide();
            }
        }
    }
}
