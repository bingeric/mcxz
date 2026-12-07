package io.github.mcxz.app.resource;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Represents a file that could not be fetched directly (for example a CurseForge
 * mod with {@code allowModDistribution=false} or a CurseForge modpack entry when
 * no API key is configured) and therefore needs manual browser download.
 */
public record ManualDownloadItem(
        String displayName,
        String fileName,
        String webUrl,
        Path targetDirectory) {

    public ManualDownloadItem {
        displayName = displayName == null || displayName.isBlank() ? (fileName == null ? "" : fileName) : displayName;
        fileName = fileName == null ? "" : fileName;
        webUrl = webUrl == null ? "" : webUrl;
        Objects.requireNonNull(targetDirectory, "targetDirectory");
    }
}
