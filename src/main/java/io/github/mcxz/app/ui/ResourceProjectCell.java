package io.github.mcxz.app.ui;

import io.github.mcxz.app.i18n.Messages;
import io.github.mcxz.app.resource.ResourceProject;
import io.github.mcxz.app.resource.ResourceType;
import java.util.Locale;
import java.util.function.Consumer;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.OverrunStyle;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * Renders one {@link ResourceProject} row with an async thumbnail (or letter
 * fallback badge), title, author, summary, download count, and install button.
 */
final class ResourceProjectCell extends ListCell<ResourceProject> {

    private final IconCache iconCache;
    private final Consumer<ResourceProject> onSelect;

    private final HBox root = new HBox(10);
    private final StackPane iconBox = new StackPane();
    private final ImageView iconView = new ImageView();
    private final Label initialLabel = new Label();
    private final Label titleLabel = new Label();
    private final Label authorLabel = new Label();
    private final Label descLabel = new Label();
    private final Label metaLabel = new Label();
    private final Button actionButton = new Button();

    private String boundIconUrl = "";

    ResourceProjectCell(IconCache iconCache, Consumer<ResourceProject> onSelect) {
        this.iconCache = iconCache;
        this.onSelect = onSelect;

        iconBox.getStyleClass().add("resource-icon-box");
        iconView.setFitWidth(40);
        iconView.setFitHeight(40);
        iconView.setPreserveRatio(true);
        iconView.setSmooth(true);
        initialLabel.getStyleClass().add("resource-icon-initial");
        iconBox.getChildren().addAll(initialLabel, iconView);

        titleLabel.getStyleClass().add("resource-title");
        titleLabel.setMinWidth(0);
        titleLabel.setTextOverrun(OverrunStyle.ELLIPSIS);

        authorLabel.getStyleClass().add("muted");
        authorLabel.setMinWidth(Region.USE_PREF_SIZE);

        HBox titleRow = new HBox(8, titleLabel, authorLabel);
        titleRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(titleLabel, Priority.SOMETIMES);

        descLabel.getStyleClass().add("resource-desc");
        descLabel.setWrapText(false);
        descLabel.setMinWidth(0);
        descLabel.setTextOverrun(OverrunStyle.ELLIPSIS);

        metaLabel.getStyleClass().add("muted");
        metaLabel.setMinWidth(0);
        metaLabel.setTextOverrun(OverrunStyle.ELLIPSIS);

        VBox textCol = new VBox(3, titleRow, descLabel, metaLabel);
        textCol.setMinWidth(0);
        HBox.setHgrow(textCol, Priority.ALWAYS);

        actionButton.getStyleClass().addAll("button-secondary", "button-small");
        actionButton.setMinWidth(Region.USE_PREF_SIZE);
        actionButton.setOnAction(e -> {
            ResourceProject item = getItem();
            if (item != null && this.onSelect != null) {
                this.onSelect.accept(item);
            }
        });

        root.setAlignment(Pos.CENTER_LEFT);
        root.getChildren().addAll(iconBox, textCol, actionButton);
    }

    @Override
    protected void updateItem(ResourceProject item, boolean empty) {
        super.updateItem(item, empty);
        if (empty || item == null) {
            boundIconUrl = "";
            iconView.setImage(null);
            setText(null);
            setGraphic(null);
            return;
        }

        titleLabel.setText(item.title());
        authorLabel.setText(item.author().isEmpty() ? "" : "by " + item.author());
        descLabel.setText(item.description());

        String downloadsText = Messages.get("resource.downloads.count", formatDownloads(item.downloads()));
        String categories = item.categories().isEmpty()
                ? ""
                : " \u00b7 " + String.join(", ", item.categories().subList(0, Math.min(3, item.categories().size())));
        metaLabel.setText(downloadsText + categories);

        actionButton.setText(item.type() == ResourceType.MODPACK
                ? Messages.get("modpack.button.install")
                : Messages.get("resource.button.selectVersion"));

        String initial = item.title().isEmpty()
                ? "?"
                : item.title().substring(0, 1).toUpperCase(Locale.ROOT);
        initialLabel.setText(initial);

        String url = item.iconUrl();
        boundIconUrl = url;
        Image cached = iconCache == null ? null : iconCache.getCached(url);
        if (cached != null) {
            iconView.setImage(cached);
            iconView.setVisible(true);
            initialLabel.setVisible(false);
        } else {
            iconView.setImage(null);
            iconView.setVisible(false);
            initialLabel.setVisible(true);
            if (iconCache != null && !url.isEmpty()) {
                iconCache.loadAsync(url, loaded -> {
                    if (url.equals(boundIconUrl)) {
                        iconView.setImage(loaded);
                        iconView.setVisible(true);
                        initialLabel.setVisible(false);
                    }
                });
            }
        }

        setText(null);
        setGraphic(root);
    }

    static String formatDownloads(long count) {
        if (count >= 1_000_000) {
            return String.format(Locale.ROOT, "%.1fM", count / 1_000_000.0);
        }
        if (count >= 1_000) {
            return String.format(Locale.ROOT, "%.1fK", count / 1_000.0);
        }
        return Long.toString(count);
    }
}
