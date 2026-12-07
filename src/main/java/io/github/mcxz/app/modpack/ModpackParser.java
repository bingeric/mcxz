package io.github.mcxz.app.modpack;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.i18n.Messages;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.zip.ZipFile;

/**
 * Inspects a local modpack archive ({@code .mrpack} or CurseForge {@code .zip})
 * and dispatches to the matching format parser.
 */
public final class ModpackParser {

    private ModpackParser() {
    }

    public static ModpackManifest inspect(Path archivePath) throws ModpackException {
        Objects.requireNonNull(archivePath, "archivePath");
        if (!Files.isRegularFile(archivePath)) {
            throw new ModpackException(new AppError(
                    ErrorType.NOT_FOUND,
                    "err.modpack.fileNotFound",
                    List.of(archivePath.getFileName().toString()),
                    "modpack archive not found: " + archivePath));
        }
        try (ZipFile zip = new ZipFile(archivePath.toFile())) {
            if (zip.getEntry(MrpackParser.INDEX_ENTRY) != null) {
                return MrpackParser.parse(zip);
            }
            if (zip.getEntry(CurseForgePackParser.MANIFEST_ENTRY) != null) {
                return CurseForgePackParser.parse(zip);
            }
            throw new ModpackException(new AppError(
                    ErrorType.METADATA_INVALID,
                    "err.modpack.unsupportedFormat",
                    List.of(archivePath.getFileName().toString()),
                    "archive contains neither modrinth.index.json nor manifest.json"));
        } catch (ModpackException e) {
            throw e;
        } catch (IOException e) {
            throw new ModpackException(new AppError(
                    ErrorType.METADATA_INVALID,
                    "err.modpack.unreadableArchive",
                    List.of(archivePath.getFileName().toString()),
                    e.getClass().getSimpleName() + ": " + e.getMessage(), e));
        }
    }

    /** Checked exception carrying a typed {@link AppError} for modpack parse/install errors. */
    public static final class ModpackException extends Exception {
        private final AppError error;

        public ModpackException(AppError error) {
            super(error.describe(Messages.ENGLISH));
            this.error = Objects.requireNonNull(error, "error");
        }

        public AppError error() {
            return error;
        }
    }
}
