package io.github.mcxz.app.ui;

import io.github.mcxz.app.domain.MinecraftVersion;
import io.github.mcxz.app.domain.VersionType;
import io.github.mcxz.app.i18n.Messages;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.function.Supplier;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

/**
 * Renders one {@link MinecraftVersion} row with type badge, optional installed
 * indicator, and formatted release date.
 */
final class VersionListCell extends ListCell<MinecraftVersion> {

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault());

    private final Supplier<Map<String, Integer>> installedCountsByMc;
    private final HBox row = new HBox(8);
    private final Label idLabel = new Label();
    private final Label installedBadge = new Label();
    private final Region spacer = new Region();
    private final Label typeBadge = new Label();
    private final Label dateLabel = new Label();

    VersionListCell(Supplier<Map<String, Integer>> installedCountsByMc) {
        this.installedCountsByMc = installedCountsByMc;

        row.setAlignment(Pos.CENTER_LEFT);
        idLabel.getStyleClass().add("version-cell-id");
        idLabel.setMinWidth(50);
        installedBadge.getStyleClass().addAll("badge", "badge-installed");
        installedBadge.setMinWidth(Region.USE_PREF_SIZE);
        installedBadge.setManaged(false);
        installedBadge.setVisible(false);

        typeBadge.getStyleClass().add("badge");
        typeBadge.setMinWidth(Region.USE_PREF_SIZE);
        dateLabel.getStyleClass().add("version-cell-date");
        dateLabel.setMinWidth(Region.USE_PREF_SIZE);
        HBox.setHgrow(spacer, Priority.ALWAYS);

        row.getChildren().addAll(idLabel, installedBadge, spacer, typeBadge, dateLabel);
    }

    @Override
    protected void updateItem(MinecraftVersion item, boolean empty) {
        super.updateItem(item, empty);
        if (empty || item == null) {
            setText(null);
            setGraphic(null);
            return;
        }

        idLabel.setText(item.id());

        Map<String, Integer> counts = installedCountsByMc.get();
        int installedCount = counts == null ? 0 : counts.getOrDefault(item.id(), 0);
        boolean isInstalled = installedCount > 0;
        installedBadge.setText(installedCount > 1
                ? Messages.get("app.badge.installedCount", installedCount)
                : Messages.get("app.badge.installed"));
        installedBadge.setVisible(isInstalled);
        installedBadge.setManaged(isInstalled);

        typeBadge.getStyleClass().removeAll("badge-release", "badge-snapshot", "badge-old");
        typeBadge.setText(typeLabel(item.type()));
        typeBadge.getStyleClass().add(typeStyleClass(item.type()));

        dateLabel.setText(DATE_FORMAT.format(item.releaseTime()));

        setText(null);
        setGraphic(row);
    }

    static String typeLabel(VersionType type) {
        return switch (type) {
            case RELEASE -> Messages.get("version.release");
            case SNAPSHOT -> Messages.get("version.snapshot");
            case OLD_BETA, OLD_ALPHA -> Messages.get("version.old");
        };
    }

    private static String typeStyleClass(VersionType type) {
        return switch (type) {
            case RELEASE -> "badge-release";
            case SNAPSHOT -> "badge-snapshot";
            case OLD_BETA, OLD_ALPHA -> "badge-old";
        };
    }
}
