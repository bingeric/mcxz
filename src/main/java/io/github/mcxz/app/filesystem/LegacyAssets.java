package io.github.mcxz.app.filesystem;

import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.logging.AppLogger;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Copies asset objects into the flat directories a legacy game reads.
 *
 * <p>Kept out of the installer so it can be tested without a download layer: the
 * only inputs are files that already exist and a list of names, so a test can
 * create a fake {@code assets/objects} tree and assert on the result.
 *
 * <p>Only pre-1.7 versions need this. They read {@code resources/} or
 * {@code assets/virtual/<index>/} instead of addressing objects by hash, so
 * without the copies the game starts with no sound, no language files and no
 * textures outside the jar.
 */
public final class LegacyAssets {

    /** How one target was produced. */
    public enum Placement {
        /** Hard-linked to the object; costs an inode and no space. */
        LINKED,
        /** Copied because the filesystem refused a link. */
        COPIED,
        /** Already present with the same size. */
        SKIPPED,
        /** Could not be placed; the caller reports the failure. */
        FAILED
    }

    /**
     * The outcome of a materialisation run.
     *
     * @param linked number of hard links created
     * @param copied number of full copies made
     * @param skipped number of targets already correct
     * @param failures relative paths that could not be placed
     */
    public record Summary(int linked, int copied, int skipped, List<String> failures) {
        public Summary {
            failures = List.copyOf(failures);
        }

        /** Returns whether every target was placed. */
        public boolean ok() {
            return failures.isEmpty();
        }

        /** Returns how many targets were handled in total. */
        public int total() {
            return linked + copied + skipped + failures.size();
        }
    }

    private final AppLogger logger;

    /**
     * Creates the helper.
     *
     * @param logger where per-file warnings go
     */
    public LegacyAssets(AppLogger logger) {
        this.logger = logger;
    }

    /**
     * Places every object of a step at the paths the legacy game reads.
     *
     * @param step the materialisation step
     * @param gameDirectory the game directory
     * @return what happened, never {@code null}
     */
    public Summary materialize(InstallPlan.MaterializeAssetsStep step, Path gameDirectory) {
        int linked = 0;
        int copied = 0;
        int skipped = 0;
        List<String> failures = new ArrayList<>();

        for (InstallPlan.AssetLink link : step.objects()) {
            Path source = gameDirectory.resolve(link.objectPath());
            if (!Files.isRegularFile(source)) {
                // The object was supposed to be downloaded. Missing means the
                // download layer lost a file; writing an empty stand-in would
                // turn a loud failure into a silent one.
                failures.add(link.objectPath());
                continue;
            }
            if (step.mapToResources()) {
                Placement placement = place(source, gameDirectory, "resources/" + link.name());
                switch (placement) {
                    case LINKED -> linked++;
                    case COPIED -> copied++;
                    case SKIPPED -> skipped++;
                    case FAILED -> failures.add("resources/" + link.name());
                }
            }
            if (step.virtual()) {
                String target = "assets/virtual/" + step.assetIndexId() + "/" + link.name();
                Placement placement = place(source, gameDirectory, target);
                switch (placement) {
                    case LINKED -> linked++;
                    case COPIED -> copied++;
                    case SKIPPED -> skipped++;
                    case FAILED -> failures.add(target);
                }
            }
        }

        logger.info("Legacy assets: " + linked + " linked, " + copied + " copied, "
                + skipped + " already present, " + failures.size() + " failed");
        return new Summary(linked, copied, skipped, failures);
    }

    /**
     * Places one object at one legacy path.
     *
     * <p>A hard link is tried first because the content is already on disk: it
     * costs an inode and no space, while a copy duplicates hundreds of megabytes
     * for a version that is often started once out of curiosity. Linking fails
     * legitimately on another filesystem, on a network share, or when Windows
     * refuses a link across volumes, so each failure falls back to a copy rather
     * than aborting the install.
     *
     * @param source the existing object
     * @param gameDirectory the game directory
     * @param relativePath the legacy path to create
     * @return what happened
     */
    Placement place(Path source, Path gameDirectory, String relativePath) {
        try {
            Path target = resolveInside(gameDirectory, relativePath);
            long sourceSize = Files.size(source);
            if (Files.isRegularFile(target) && Files.size(target) == sourceSize) {
                return Placement.SKIPPED;
            }
            Files.createDirectories(target.getParent());
            if (Files.isRegularFile(target)) {
                // A stale file of the wrong size would make the game read
                // garbage, and the link would fail on "already exists".
                Files.delete(target);
            }
            try {
                Files.createLink(target, source);
                return Placement.LINKED;
            } catch (IOException | UnsupportedOperationException linkFailed) {
                Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                return Placement.COPIED;
            }
        } catch (IOException | RuntimeException e) {
            logger.warn("Could not place " + relativePath + ": " + e.getClass().getSimpleName());
            return Placement.FAILED;
        }
    }

    /**
     * Resolves a legacy path while refusing to leave the game directory.
     *
     * <p>Asset names come from a remote index, so they are untrusted input: an
     * index containing {@code ../../} must not be able to write outside the
     * folder the user picked.
     *
     * @param gameDirectory the game directory
     * @param relativePath the candidate path
     * @return the absolute target
     * @throws IOException if the path escapes the game directory
     */
    private static Path resolveInside(Path gameDirectory, String relativePath) throws IOException {
        Path root = gameDirectory.toAbsolutePath().normalize();
        Path target = root.resolve(relativePath).normalize();
        if (!target.startsWith(root) || target.equals(root)) {
            throw new IOException("path escapes the game directory: " + relativePath);
        }
        return target;
    }
}
