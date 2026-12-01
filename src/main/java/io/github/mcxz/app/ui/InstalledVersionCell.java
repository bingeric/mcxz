package io.github.mcxz.app.ui;

import io.github.mcxz.app.filesystem.InstalledVersion;
import io.github.mcxz.app.i18n.Messages;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.OverrunStyle;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Renders one installed version row with loader/base badges, isolation metadata,
 * and quick actions (open version folder, open mods folder, delete).
 */
final class InstalledVersionCell extends ListCell<InstalledVersion> {

    private final Consumer<InstalledVersion> onOpenVersionDir;
    private final Consumer<InstalledVersion> onOpenModsDir;
    private final Consumer<InstalledVersion> onDelete;

    private final VBox container = new VBox(5);
    private final Label idLabel = new Label();
    private final Label loaderBadge = new Label();
    private final Label baseBadge = new Label();
    private final Label metaLabel = new Label();
    private final Button openVersionButton = new Button();
    private final Button openModsButton = new Button();
    private final Button deleteButton = new Button();

    InstalledVersionCell(
            Consumer<InstalledVersion> onOpenVersionDir,
            Consumer<InstalledVersion> onOpenModsDir,
            Consumer<InstalledVersion> onDelete) {
        this.onOpenVersionDir = onOpenVersionDir;
        this.onOpenModsDir = onOpenModsDir;
        this.onDelete = onDelete;

        idLabel.getStyleClass().add("version-cell-id");
        idLabel.setMinWidth(0);
        idLabel.setTextOverrun(OverrunStyle.ELLIPSIS);
        HBox.setHgrow(idLabel, Priority.SOMETIMES);

        loaderBadge.getStyleClass().addAll("badge", "badge-installed");
        loaderBadge.setMinWidth(Region.USE_PREF_SIZE);
        baseBadge.getStyleClass().addAll("badge", "badge-old");
        baseBadge.setMinWidth(Region.USE_PREF_SIZE);

        HBox topRow = new HBox(6, idLabel, loaderBadge, baseBadge);
        topRow.setAlignment(Pos.CENTER_LEFT);

        metaLabel.getStyleClass().add("muted");
        metaLabel.setMinWidth(0);
        metaLabel.setTextOverrun(OverrunStyle.ELLIPSIS);
        HBox.setHgrow(metaLabel, Priority.ALWAYS);

        openVersionButton.getStyleClass().addAll("button-secondary", "button-small");
        openVersionButton.setMinWidth(Region.USE_PREF_SIZE);
        openVersionButton.setOnAction(e -> {
            InstalledVersion item = getItem();
            if (item != null && this.onOpenVersionDir != null) {
                this.onOpenVersionDir.accept(item);
            }
        });

        openModsButton.getStyleClass().addAll("button-secondary", "button-small");
        openModsButton.setMinWidth(Region.USE_PREF_SIZE);
        openModsButton.setOnAction(e -> {
            InstalledVersion item = getItem();
            if (item != null && this.onOpenModsDir != null) {
                this.onOpenModsDir.accept(item);
            }
        });

        deleteButton.getStyleClass().addAll("button-danger-outline", "button-small");
        deleteButton.setMinWidth(Region.USE_PREF_SIZE);
        deleteButton.setOnAction(e -> {
            InstalledVersion item = getItem();
            if (item != null && this.onDelete != null) {
                this.onDelete.accept(item);
            }
        });

        HBox bottomRow = new HBox(6, metaLabel, openVersionButton, openModsButton, deleteButton);
        bottomRow.setAlignment(Pos.CENTER_LEFT);

        container.getChildren().addAll(topRow, bottomRow);
    }

    @Override
    protected void updateItem(InstalledVersion item, boolean empty) {
        super.updateItem(item, empty);
        if (empty || item == null) {
            setText(null);
            setGraphic(null);
            return;
        }

        idLabel.setText(item.id());

        boolean hasLoader = !item.loaderSummary().isEmpty();
        loaderBadge.setText(item.loaderSummary());
        loaderBadge.setVisible(hasLoader);
        loaderBadge.setManaged(hasLoader);

        boolean showBase = !item.minecraftVersion().equals(item.id());
        baseBadge.setText("MC " + item.minecraftVersion());
        baseBadge.setVisible(showBase);
        baseBadge.setManaged(showBase);

        List<String> parts = new ArrayList<>();
        parts.add(Messages.get(item.isolated()
                ? "app.installed.meta.isolated"
                : "app.installed.meta.shared"));
        if (item.modCount() > 0) {
            parts.add(Messages.get("app.installed.meta.mods", item.modCount()));
        }
        if (item.hasSaves()) {
            parts.add(Messages.get("app.installed.meta.hasSaves"));
        }
        metaLabel.setText(String.join(" \u00b7 ", parts));

        openVersionButton.setText(Messages.get("app.installed.button.openVersion"));
        openModsButton.setText(Messages.get("app.installed.button.openMods"));
        deleteButton.setText(Messages.get("app.installed.button.delete"));

        setText(null);
        setGraphic(container);
    }
}
