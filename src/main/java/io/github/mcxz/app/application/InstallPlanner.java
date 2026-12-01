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
        return plan(gameDirectory, vanillaVersion, vanillaJson, vanillaRawJson, assetIndex,
                loader, loaderProvider, loaderVersion, loaderAddition, true);
    }

    /**
     * Builds a plan with explicit version-isolation preference.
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
            LoaderProvider.LoaderAddition loaderAddition,
            boolean isolated) {
        return plan(gameDirectory, vanillaVersion, vanillaJson, vanillaRawJson, assetIndex,
                loader, loaderProvider, loaderVersion, loaderAddition, isolated, "");
    }

    /**
     * Builds a plan with explicit version-isolation preference and optional custom version ID.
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
            LoaderProvider.LoaderAddition loaderAddition,
            boolean isolated,
            String customVersionId) {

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

        String defaultVersionId = loader.isModLoader()
                ? Objects.requireNonNull(loaderProvider, "loaderProvider")
                        .resultingVersionId(vanillaVersion, loaderVersion)
                : vanillaVersion;

        String requestedCustom = customVersionId == null ? "" : customVersionId.trim();
        String versionId;
        if (!requestedCustom.isEmpty()) {
            if (!io.github.mcxz.app.filesystem.GameDirectory.isValidVersionId(requestedCustom)) {
                throw new IllegalArgumentException("invalid custom version id: " + requestedCustom);
            }
            versionId = requestedCustom;
        } else {
            versionId = defaultVersionId;
        }

        List<ManagedFile> files = new ArrayList<>();
        List<InstallPlan.InstallStep> steps = new ArrayList<>();

        String vanillaJarPath = VanillaFileCollector.versionJarPath(vanillaJson.id());
        String vanillaJsonPath = VanillaFileCollector.versionJsonPath(vanillaJson.id());
        String defaultJsonPath = VanillaFileCollector.versionJsonPath(defaultVersionId);
        String targetJarPath = VanillaFileCollector.versionJarPath(versionId);
        String targetJsonPath = VanillaFileCollector.versionJsonPath(versionId);

        for (ManagedFile vanillaFile : vanilla.files()) {
            if (vanillaFile.relativePath().equals(vanillaJsonPath)) {
                if (loader.isModLoader()) {
                    // Self-contained mod-loader versions write only versions/<id>/<id>.json,
                    // never a separate standalone vanilla entry under versions/<mc>/.
                    continue;
                }
                if (!vanillaJsonPath.equals(targetJsonPath)) {
                    files.add(ManagedFile.produced(targetJsonPath));
                    continue;
                }
            }
            if (vanillaFile.relativePath().equals(vanillaJarPath)
                    && !vanillaJarPath.equals(targetJarPath)) {
                files.add(new ManagedFile(
                        targetJarPath,
                        vanillaFile.integrity(),
                        vanillaFile.urlToDownload(),
                        vanillaFile.executable()));
                continue;
            }
            files.add(vanillaFile);
        }

        if (!loader.isModLoader()) {
            String vanillaJsonContent = versionId.equals(vanillaVersion)
                    ? vanillaRawJson
                    : VersionJsonMerger.renameVanilla(vanillaRawJson, versionId, vanillaVersion);
            // The vanilla version JSON is written by a step so the plan carries the
            // exact bytes.
            steps.add(new InstallPlan.WriteTextStep(
                    targetJsonPath,
                    vanillaJsonContent,
                    Note.of("step.writeVanillaJson", versionId)));
        }

        // Pre-1.7 versions read assets from a flat directory instead of the
        // content-addressed store. The official launcher builds those copies, so
        // without them an old version installs "successfully" and then starts
        // with no sound, no language files and no textures for anything the
        // index maps outside the jar.
        addAssetMaterialisation(steps, vanillaJson, assetIndex);

        int requiredJava = vanilla.requiredJavaMajor();

        if (loader.isModLoader()) {
            if (loaderAddition == null) {
                throw new IllegalArgumentException(
                        "a loader install needs the provider's additions; got null for " + loader);
            }
            String defaultModsPrefix = "versions/" + defaultVersionId + "/mods/";
            String targetModsPrefix = "versions/" + versionId + "/mods/";
            for (ManagedFile additionFile : loaderAddition.files()) {
                if (additionFile.relativePath().equals(defaultJsonPath)
                        && !defaultJsonPath.equals(targetJsonPath)) {
                    files.add(ManagedFile.produced(targetJsonPath));
                } else if (!defaultModsPrefix.equals(targetModsPrefix)
                        && additionFile.relativePath().startsWith(defaultModsPrefix)) {
                    String remapped = targetModsPrefix
                            + additionFile.relativePath().substring(defaultModsPrefix.length());
                    files.add(new ManagedFile(
                            remapped,
                            additionFile.integrity(),
                            additionFile.urlToDownload(),
                            additionFile.executable()));
                } else {
                    files.add(additionFile);
                }
            }
            if (files.stream().noneMatch(f -> f.relativePath().equals(targetJsonPath))) {
                files.add(ManagedFile.produced(targetJsonPath));
            }
            for (InstallPlan.InstallStep step : loaderAddition.steps()) {
                if (step instanceof InstallPlan.WriteTextStep write
                        && (write.relativePath().equals(defaultJsonPath)
                                || write.relativePath().equals(targetJsonPath))) {
                    String mergedJson = VersionJsonMerger.merge(
                            vanillaRawJson, write.content(), versionId, vanillaVersion);
                    steps.add(new InstallPlan.WriteTextStep(
                            targetJsonPath, mergedJson, write.description()));
                } else if (step instanceof InstallPlan.ProcessorStep processor) {
                    steps.add(redirectProcessorMinecraftJar(
                            processor, vanillaJarPath, targetJarPath));
                } else {
                    steps.add(step);
                }
            }
            if (loaderAddition.requiredJavaMajor() > 0) {
                requiredJava = Math.max(requiredJava, loaderAddition.requiredJavaMajor());
            }
            if (versionId.equals(vanillaVersion) && requestedCustom.isEmpty()) {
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
                requiredJava,
                isolated);
        return new Planned(plan, warnings);
    }

    private static InstallPlan.ProcessorStep redirectProcessorMinecraftJar(
            InstallPlan.ProcessorStep processor,
            String vanillaJarPath,
            String targetJarPath) {
        if (vanillaJarPath.equals(targetJarPath)) {
            return processor;
        }
        boolean changed = false;
        List<InstallPlan.ProcArg> mappedArgs = new ArrayList<>(processor.arguments().size());
        for (InstallPlan.ProcArg arg : processor.arguments()) {
            if (arg instanceof InstallPlan.ProcArg.GameFile gf
                    && vanillaJarPath.equals(gf.relativePath())) {
                mappedArgs.add(new InstallPlan.ProcArg.GameFile(targetJarPath));
                changed = true;
            } else {
                mappedArgs.add(arg);
            }
        }
        if (!changed) {
            return processor;
        }
        return new InstallPlan.ProcessorStep(
                processor.processorName(),
                processor.mainJarPath(),
                processor.classpath(),
                mappedArgs,
                processor.outputs(),
                processor.archiveExtraction());
    }

    /**
     * Appends the legacy asset copy step when the index asks for one.
     *
     * <p>The decision lives here rather than in {@code VanillaFileCollector}
     * because it is a plan step, not a download: the collector's contract is
     * "which files must be fetched", and these files are already fetched. Keeping
     * them apart also means a modern version pays nothing for this code path.
     *
     * @param steps the step list to extend
     * @param vanillaJson the vanilla version JSON, used for the index id fallback
     * @param assetIndex the parsed index, may be {@code null}
     */
    private static void addAssetMaterialisation(
            List<InstallPlan.InstallStep> steps,
            VersionJson vanillaJson,
            AssetIndexFile assetIndex) {
        if (assetIndex == null || !assetIndex.needsMaterialisation()) {
            return;
        }
        List<InstallPlan.AssetLink> links = assetIndex.assetLinks();
        if (links.isEmpty()) {
            // An empty index has nothing to copy. Building the step would fail
            // validation, and silently dropping the flag is right: there is no
            // asset to place.
            return;
        }
        steps.add(new InstallPlan.MaterializeAssetsStep(
                assetIndex.id(),
                assetIndex.virtual(),
                assetIndex.mapToResources(),
                links));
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
