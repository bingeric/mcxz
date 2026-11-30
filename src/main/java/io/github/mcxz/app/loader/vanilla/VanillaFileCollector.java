package io.github.mcxz.app.loader.vanilla;

import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.domain.Note;
import io.github.mcxz.app.domain.ResourceKind;
import io.github.mcxz.app.metadata.AssetIndexFile;
import io.github.mcxz.app.metadata.Library;
import io.github.mcxz.app.metadata.Rule;
import io.github.mcxz.app.metadata.VersionJson;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Turns a vanilla {@link VersionJson} into the list of files that must exist.
 *
 * <p>This is the largest single piece of domain logic in the installer, and it is
 * deliberately pure: it takes parsed metadata and returns files. No HTTP, no disk,
 * so every branch is testable from a fixture.
 *
 * <h2>What a modern version needs</h2>
 *
 * <ol>
 *   <li>the version JSON itself, written by the installer rather than downloaded
 *   <li>the client jar
 *   <li>every library that applies to the current platform, including the
 *       classifier variants that replaced the legacy {@code natives} map
 *   <li>the asset index, then every object it lists
 *   <li>logging configuration, if the version JSON carries one
 * </ol>
 *
 * <p>Older versions need some special handling; see {@link #collectNatives} and
 * {@link #legacyAssets}.
 */
public final class VanillaFileCollector {

    /**
     * Libraries whose URL is absent from the metadata and which therefore have to
     * be fetched from a Maven root. Mojang stopped publishing URLs for a handful
     * of artifacts at various points; the coordinates are stable so the Maven
     * layout can be derived from them.
     */
    private static final Set<String> URL_LESS_ALLOWED = Set.of(
            "org.lwjgl", "org.lwjgl.lwjgl", "tv.twitch", "net.java.jinput");

    private final Rule.Platform platform;
    private final Rule.FeatureSet features;

    public VanillaFileCollector(Rule.Platform platform, Rule.FeatureSet features) {
        this.platform = platform == null ? Rule.Platform.current() : platform;
        this.features = features == null ? Rule.FeatureSet.none() : features;
    }

    /**
     * The outcome of planning one game version.
     *
     * @param files every file that must exist, in a stable order
     * @param versionJsonText the exact JSON text to write to {@code versions/<id>/<id>.json}
     * @param requiredJavaMajor the Java feature release the game needs
     * @param warnings non-fatal observations worth showing to the user
     */
    public record Collected(
            List<ManagedFile> files,
            String versionJsonText,
            int requiredJavaMajor,
            List<Note> warnings) {

        public Collected {
            files = List.copyOf(files);
            warnings = List.copyOf(warnings);
        }
    }

    /**
     * Collects everything a vanilla install needs.
     *
     * @param json the parsed version JSON
     * @param assetIndex the parsed asset index, or {@code null} when the version
     *     has none
     * @param rawJson the original document text, written verbatim
     */
    public Collected collect(VersionJson json, AssetIndexFile assetIndex, String rawJson) {
        List<ManagedFile> files = new ArrayList<>();
        List<Note> warnings = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        addVersionJson(files, seen, json, rawJson);
        addClientJar(files, seen, json, warnings);
        addLibraries(files, seen, json, warnings);
        addAssets(files, seen, json, assetIndex);
        addLoggingConfig(files, seen, json, warnings);

        int requiredJava = json.javaVersion() == null ? 8 : json.javaVersion().majorVersion();
        return new Collected(files, rawJson, requiredJava, warnings);
    }

    private void addVersionJson(
            List<ManagedFile> files, Set<String> seen, VersionJson json, String rawJson) {
        // The version JSON is written as a step by the planner, but it is also a
        // required file: the launcher reads it to know the main class. Keeping it
        // in the file list means verification covers it too.
        add(files, seen, ManagedFile.produced(versionJsonPath(json.id())));
    }

    /** {@code versions/<id>/<id>.json}. */
    public static String versionJsonPath(String versionId) {
        return "versions/" + versionId + "/" + versionId + ".json";
    }

    /** {@code versions/<id>/<id>.jar}. */
    public static String versionJarPath(String versionId) {
        return "versions/" + versionId + "/" + versionId + ".jar";
    }

    private void addClientJar(
            List<ManagedFile> files, Set<String> seen, VersionJson json, List<Note> warnings) {
        JsonDownloads client = findClient(json);
        if (client == null) {
            // Every release since the beginning of the version JSON format has a
            // client download. Its absence means the document is not what we think.
            warnings.add(Note.of("note.client.noUrl", json.id()));
            return;
        }
        URI url = client.uri();
        if (url == null) {
            warnings.add(Note.of("note.client.invalidUrl", json.id()));
            return;
        }
        add(files, seen, new ManagedFile(
                versionJarPath(json.id()), client.integrity(), url, false));
    }

    private record JsonDownloads(FileIntegrity integrity, URI uri) {
    }

    private JsonDownloads findClient(VersionJson json) {
        var node = json.raw() == null ? null : json.raw().get("downloads");
        if (node == null || !node.isObject()) {
            return null;
        }
        var clientNode = node.get("client");
        if (clientNode == null || !clientNode.isObject()) {
            return null;
        }
        String url = io.github.mcxz.app.metadata.MetadataMapper.optionalText(clientNode, "url", "");
        String sha1 = io.github.mcxz.app.metadata.MetadataMapper.normalizeHex(
                io.github.mcxz.app.metadata.MetadataMapper.optionalText(clientNode, "sha1", ""));
        long size = io.github.mcxz.app.metadata.MetadataMapper.optionalLong(clientNode, "size", -1L);
        if (url.isBlank()) {
            return null;
        }
        try {
            return new JsonDownloads(FileIntegrity.ofSha1(size, sha1), URI.create(url));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void addLibraries(
            List<ManagedFile> files, Set<String> seen, VersionJson json, List<Note> warnings) {
        for (Library library : json.libraries()) {
            if (!library.applies(platform, features)) {
                continue;
            }
            boolean addedArtifact = false;
            Library.Artifact artifact = library.downloads() == null
                    ? null
                    : library.downloads().artifact();
            if (artifact != null) {
                if (addArtifact(files, seen, artifact, library.coordinate(), warnings)) {
                    addedArtifact = true;
                }
            }
            addedArtifact |= collectNatives(files, seen, library, warnings);
            if (!addedArtifact && artifact == null) {
                if (library.natives().isEmpty()
                        && (library.downloads() == null || library.downloads().classifiers().isEmpty())
                        && isUrlLessAllowed(library.coordinate())) {
                    try {
                        var coord = io.github.mcxz.app.metadata.MavenCoordinates.parse(library.name());
                        String relativePath = "libraries/" + coord.mavenPath();
                        URI url = URI.create(LIBRARIES_MAVEN_ROOT + coord.mavenPath());
                        warnings.add(Note.of("note.library.noUrlGuessed", library.coordinate()));
                        add(files, seen, new ManagedFile(relativePath, FileIntegrity.UNKNOWN, url, false));
                        addedArtifact = true;
                    } catch (IllegalArgumentException ignored) {
                        // Fall through to the warning below.
                    }
                }
                // A library with classifiers but no main artifact is normal for
                // natives-only entries; anything else is worth a warning.
                if (!addedArtifact && library.classifier().isEmpty() && library.nativeClassifierFor(platform).isEmpty()) {
                    warnings.add(Note.of("note.library.noDownloads", library.coordinate()));
                }
            }
        }
    }

    /**
     * Resolves the legacy {@code natives} block into concrete jars.
     *
     * <p>Two shapes exist in the wild: a {@code natives} map with an
     * architecture placeholder that indexes into {@code classifiers}, and modern
     * libraries that simply list several classifiers with rules. Both are handled
     * here because old versions still need the first form.
     */
    private boolean collectNatives(
            List<ManagedFile> files, Set<String> seen, Library library, List<Note> warnings) {
        if (library.downloads() == null) {
            return false;
        }
        boolean added = false;
        var classifiers = library.downloads().classifiers();
        if (classifiers.isEmpty()) {
            return false;
        }
        String nativeClassifier = library.nativeClassifierFor(platform).orElse("");
        if (!nativeClassifier.isBlank()) {
            Library.Artifact nativeArtifact = classifiers.get(nativeClassifier);
            if (nativeArtifact == null) {
                warnings.add(Note.of("note.library.nativeMissing", library.coordinate(), nativeClassifier));
                return false;
            }
            added |= addArtifact(files, seen, nativeArtifact, library.coordinate(), warnings);
        }
        return added;
    }

    private static final String LIBRARIES_MAVEN_ROOT = "https://libraries.minecraft.net/";

    private boolean addArtifact(
            List<ManagedFile> files,
            Set<String> seen,
            Library.Artifact artifact,
            String coordinate,
            List<Note> warnings) {
        if (artifact.path() == null || artifact.path().isBlank()) {
            warnings.add(Note.of("note.library.noPath", coordinate));
            return false;
        }
        String relativePath = "libraries/" + artifact.path();
        URI url = artifact.uri().orElse(null);
        if (url == null) {
            if (isUrlLessAllowed(coordinate)) {
                warnings.add(Note.of("note.library.noUrlGuessed", coordinate));
                url = URI.create(LIBRARIES_MAVEN_ROOT + artifact.path());
            } else {
                warnings.add(Note.of("note.library.noUrlSkipped", coordinate));
                return false;
            }
        }
        add(files, seen, new ManagedFile(relativePath, artifact.integrity(), url, false));
        return true;
    }

    private static boolean isUrlLessAllowed(String coordinate) {
        int colon = coordinate.indexOf(':');
        String group = colon < 0 ? coordinate : coordinate.substring(0, colon);
        return URL_LESS_ALLOWED.contains(group);
    }

    private void addAssets(
            List<ManagedFile> files,
            Set<String> seen,
            VersionJson json,
            AssetIndexFile assetIndex) {
        if (json.assetIndex() == null || !json.assetIndex().hasUrl()) {
            return;
        }
        String indexId = json.assetIndex().id();
        String indexPath = "assets/indexes/" + indexId + ".json";
        add(files, seen, new ManagedFile(
                indexPath,
                FileIntegrity.ofSha1(json.assetIndex().size(), json.assetIndex().sha1()),
                URI.create(json.assetIndex().url()),
                false));

        if (assetIndex == null) {
            return;
        }
        for (AssetIndexFile.AssetObject object : assetIndex.distinctObjects()) {
            // Objects are content addressed, so two assets with identical content
            // share one file. Building the path from the hash (not the name) is
            // what makes that deduplication work.
            add(files, seen, new ManagedFile(
                    "assets/objects/" + object.objectsPath(),
                    object.integrity(),
                    resourceUri(object.resourcePath()),
                    false));
        }
    }

    private static final String RESOURCE_CDN = "https://resources.download.minecraft.net/";

    private static URI resourceUri(String resourcePath) {
        return URI.create(RESOURCE_CDN + resourcePath);
    }

    /**
     * Adds the log4j configuration a modern client expects.
     *
     * <p>It is not strictly required to launch, but a client without it logs
     * nothing, and the file is tiny. Missing metadata is a warning, not a failure.
     */
    private void addLoggingConfig(
            List<ManagedFile> files, Set<String> seen, VersionJson json, List<Note> warnings) {
        var node = json.raw() == null ? null : json.raw().get("logging");
        if (node == null || !node.isObject()) {
            return;
        }
        var clientNode = node.get("client");
        if (clientNode == null || !clientNode.isObject()) {
            return;
        }
        var fileNode = clientNode.get("file");
        if (fileNode == null || !fileNode.isObject()) {
            return;
        }
        String id = io.github.mcxz.app.metadata.MetadataMapper.optionalText(fileNode, "id", "");
        String url = io.github.mcxz.app.metadata.MetadataMapper.optionalText(fileNode, "url", "");
        if (id.isBlank() || url.isBlank()) {
            warnings.add(Note.of("note.logConfig.skipped", json.id()));
            return;
        }
        String sha1 = io.github.mcxz.app.metadata.MetadataMapper.normalizeHex(
                io.github.mcxz.app.metadata.MetadataMapper.optionalText(fileNode, "sha1", ""));
        long size = io.github.mcxz.app.metadata.MetadataMapper.optionalLong(fileNode, "size", -1L);
        try {
            add(files, seen, new ManagedFile(
                    "assets/log_configs/" + id,
                    FileIntegrity.ofSha1(size, sha1),
                    URI.create(url),
                    false));
        } catch (IllegalArgumentException e) {
            warnings.add(Note.of("note.logConfig.invalidUrl", json.id(), url));
        }
    }

    private static void add(List<ManagedFile> files, Set<String> seen, ManagedFile file) {
        if (seen.add(file.deduplicationKey())) {
            files.add(file);
        }
    }

    /** Lower-case the platform name the way Mojang's metadata spells it. */
    public static String platformName() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return "windows";
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return "osx";
        }
        return "linux";
    }

    /** The resource kind used when a library URL has to be resolved by the source layer. */
    public static ResourceKind libraryKind() {
        return ResourceKind.LIBRARY;
    }
}
