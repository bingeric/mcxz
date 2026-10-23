package io.github.mcxz.app.application;

import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.domain.Note;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.loader.vanilla.VanillaFileCollector;
import io.github.mcxz.app.metadata.AssetIndexFile;
import io.github.mcxz.app.metadata.Rule;
import io.github.mcxz.app.metadata.VersionJson;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Turns parsed metadata plus a loader choice into a single {@link InstallPlan}.
 *
 * <p>Planning is pure: this class performs no network access and writes nothing.
 * Everything it needs has already been fetched by {@link MetadataService} and the
 * loader provider. That separation is what lets the UI show an exact plan — file
 * count, download size, steps — before the user commits to a multi-gigabyte
 * download, and it is what makes the whole planner testable from fixtures.
 *
 * <h2>Why the vanilla files come first</h2>
 *
 * <p>Mod loader profiles inherit from a vanilla version ({@code inheritsFrom}) and
 * their libraries are merged on top. The vanilla list is therefore authoritative
 * for anything both sides mention: a loader that ships a verified hash for a
 * library must not overwrite an entry the vanilla metadata already verified, and
 * a loader that ships only a URL must not silently downgrade a vanilla entry that
 * had a hash. {@link #mergeFiles} enforces both directions.
 */
public final class InstallPlanner {

    private final Rule.Platform platform;
    private final Rule.FeatureSet features;

    public InstallPlanner() {
        this(Rule.Platform.current(), Rule.FeatureSet.none());
    }

    /**
     * @param platform the OS/architecture to plan for, so tests can plan for a
     *     different platform than the one running them
     * @param features platform feature flags such as {@code has_custom_resolution}
     */
    public InstallPlanner(Rule.Platform platform, Rule.FeatureSet features) {
        this.platform = Objects.requireNonNull(platform, "platform");
        this.features = features == null ? Rule.FeatureSet.none() : features;
    }

    /**
     * The result of planning.
     *
     * @param plan the install plan
     * @param warnings non-fatal observations to surface to the user
     */
    public record Planned(InstallPlan plan, List<Note> warnings) {
        public Planned {
            Objects.requireNonNull(plan, "plan");
            warnings = List.copyOf(warnings);
        }
    }

    /**
     * Builds a plan.
     *
     * @param gameDirectory absolute target directory
     * @param vanillaVersion the base Minecraft version
     * @param vanillaJson the parsed vanilla version JSON
     * @param vanillaRawJson the vanilla JSON exactly as downloaded, written verbatim
     * @param assetIndex the parsed asset index, or {@code null} when absent
     * @param loader the loader to install
     * @param loaderProvider the provider for that loader, or {@code null} for vanilla
     * @param loaderVersion the chosen loader version, ignored for vanilla
     * @param loaderAddition what the provider contributes, or {@code null} for vanilla
     */
    public Planned plan(
            Path gameDirectory,
            String vanillaVersion,
            VersionJson vanillaJson,
            String vanillaRawJson,
            AssetIndexFile assetIndex,
            LoaderId loader,
            LoaderProvider loaderProvider,
            String loaderVersion,
            LoaderProvider.LoaderAddition loaderAddition) {

        Objects.requireNonNull(gameDirectory, "gameDirectory");
        Objects.requireNonNull(vanillaVersion, "vanillaVersion");
        Objects.requireNonNull(vanillaJson, "vanillaJson");
        Objects.requireNonNull(vanillaRawJson, "vanillaRawJson");
        Objects.requireNonNull(loader, "loader");

        if (!vanillaJson.id().equals(vanillaVersion)) {
            throw new IllegalArgumentException("version JSON id " + vanillaJson.id()
                    + " does not match the requested version " + vanillaVersion);
        }

        List<Note> warnings = new ArrayList<>();
        VanillaFileCollector.Collected vanilla = new VanillaFileCollector(platform, features)
                .collect(vanillaJson, assetIndex, vanillaRawJson);
        warnings.addAll(vanilla.warnings());

        String versionId = loader.isModLoader()
                ? Objects.requireNonNull(loaderProvider, "loaderProvider")
                        .resultingVersionId(vanillaVersion, loaderVersion)
                : vanillaVersion;

        List<ManagedFile> files = new ArrayList<>(vanilla.files());
        List<InstallPlan.InstallStep> steps = new ArrayList<>();

        // The vanilla version JSON is written by a step so the plan carries the
        // exact bytes; that step must exist before any later JSON for the same
        // version id would overwrite it.
        steps.add(new InstallPlan.WriteTextStep(
                VanillaFileCollector.versionJsonPath(vanillaJson.id()),
                vanillaRawJson,
                Note.of("step.writeVanillaJson", vanillaJson.id())));

        int requiredJava = vanilla.requiredJavaMajor();

        if (loader.isModLoader()) {
            if (loaderAddition == null) {
                throw new IllegalArgumentException(
                        "a loader install needs the provider's additions; got null for " + loader);
            }
            files.addAll(loaderAddition.files());
            steps.addAll(loaderAddition.steps());
            if (loaderAddition.requiredJavaMajor() > 0) {
                requiredJava = Math.max(requiredJava, loaderAddition.requiredJavaMajor());
            }
            if (versionId.equals(vanillaVersion)) {
                // Two different things under one id would make the launcher pick
                // one at random, and would let a loader install overwrite the
                // vanilla install the user may still want.
                warnings.add(Note.of("note.loader.sameVersionId", versionId));
            }
        }

        List<ManagedFile> merged = mergeFiles(files);
        InstallPlan plan = new InstallPlan(
                versionId,
                vanillaVersion,
                loader,
                loaderVersion == null ? "" : loaderVersion,
                gameDirectory,
                merged,
                steps,
                requiredJava);
        return new Planned(plan, warnings);
    }

    /**
     * Merges file lists, keeping the strongest integrity claim for each path.
     *
     * <p>Two conflicts are possible and both are resolved toward safety:
     *
     * <ul>
     *   <li>Same path, one entry verified and one not: the verified entry wins,
     *       regardless of which list it came from. Downloading a file we cannot
     *       check over one we can is never an improvement.
     *   <li>Same path, both verified but with different hashes: this is a real
     *       conflict that the installer cannot resolve on its own, so it fails
     *       rather than picks one. In practice this means the metadata is lying
     *       about one of the two versions and the user needs to know.
     * </ul>
     */
    static List<ManagedFile> mergeFiles(List<ManagedFile> files) {
        Map<String, ManagedFile> byPath = new LinkedHashMap<>();
        for (ManagedFile file : files) {
            String key = file.deduplicationKey();
            ManagedFile existing = byPath.get(key);
            if (existing == null) {
                byPath.put(key, file);
                continue;
            }
            byPath.put(key, mergeOne(existing, file));
        }
        return List.copyOf(byPath.values());
    }

    private static ManagedFile mergeOne(ManagedFile existing, ManagedFile incoming) {
        boolean existingVerified = existing.integrity().isVerifiable();
        boolean incomingVerified = incoming.integrity().isVerifiable();
        if (existingVerified && incomingVerified) {
            if (!hashesAgree(existing.integrity(), incoming.integrity())) {
                throw new IllegalStateException(
                        "conflicting hashes for " + existing.relativePath()
                                + ": " + describe(existing.integrity())
                                + " vs " + describe(incoming.integrity())
                                + " — refusing to guess which is correct");
            }
            // Same content, so keep whichever entry can actually be fetched.
            return existing.isDownloadable() ? existing : incoming;
        }
        if (incomingVerified && !existingVerified) {
            return incoming;
        }
        if (existingVerified) {
            return existing;
        }
        return existing.isDownloadable() ? existing : incoming;
    }

    private static boolean hashesAgree(FileIntegrity first, FileIntegrity second) {
        if (!first.sha1().isEmpty() && !second.sha1().isEmpty()) {
            return first.sha1().equalsIgnoreCase(second.sha1());
        }
        if (!first.sha256().isEmpty() && !second.sha256().isEmpty()) {
            return first.sha256().equalsIgnoreCase(second.sha256());
        }
        // One side only publishes sha1 and the other only sha256: both are
        // verified claims about the same file, so accept them. A mismatch would
        // already have been caught by the download layer's own check.
        return first.hasSize() && second.hasSize() && first.size() == second.size();
    }

    private static String describe(FileIntegrity integrity) {
        if (!integrity.sha1().isEmpty()) {
            return "sha1=" + integrity.sha1();
        }
        if (!integrity.sha256().isEmpty()) {
            return "sha256=" + integrity.sha256();
        }
        return "size=" + integrity.size();
    }
}
