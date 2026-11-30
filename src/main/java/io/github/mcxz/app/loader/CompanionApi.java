package io.github.mcxz.app.loader;

import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.metadata.MavenCoordinates;
import io.github.mcxz.app.metadata.MavenMetadata;

import java.io.IOException;
import java.net.URI;
import java.util.List;

/**
 * The companion API mod that Fabric and Quilt users almost always want.
 *
 * <p>{@code fabric-api} and {@code quilted-fabric-api} are ordinary mods: each is a
 * single jar published to a Maven repository, and it belongs in {@code mods/}. They
 * are not part of the loader, which is why the user gets a checkbox instead of an
 * implicit install.
 *
 * <p>Both are discovered by reading the repository's {@code maven-metadata.xml} and
 * keeping only the versions whose name carries the requested Minecraft version:
 * {@code fabric-api} publishes {@code 0.92.12+1.20.1}, {@code quilted-fabric-api}
 * publishes {@code 7.7.0+0.92.2-1.20.1}. The two formats put the Minecraft version
 * after different separators, so each {@link Kind} declares its own; a shared
 * heuristic would have to guess where the Minecraft version starts and would
 * eventually guess wrong.
 *
 * <p>Deliberate limits:
 * <ul>
 *   <li>No version is ever invented. If nothing published carries the requested
 *       Minecraft version this returns an empty list, and the caller decides what to
 *       tell the user — a silently missing API mod turns into "my mods do not load".</li>
 *   <li>No hash is ever invented. Each repository publishes a {@code .sha1} sidecar
 *       next to the jar; when it cannot be read the file stays unverifiable rather
 *       than acquiring a made-up digest, which is how Quilt's own launch libraries
 *       are already treated.</li>
 * </ul>
 */
public final class CompanionApi {

    private CompanionApi() {
    }

    /** The companion artifact published for each mod loader that has one. */
    public enum Kind {

        /** {@code net.fabricmc.fabric-api:fabric-api}, versioned {@code <api>+<minecraft>}. */
        FABRIC_API(
                LoaderId.FABRIC,
                "Fabric API",
                "net.fabricmc.fabric-api",
                "fabric-api",
                "https://maven.fabricmc.net/",
                "fabric/maven",
                '+'),

        /**
         * {@code org.quiltmc.quilted-fabric-api:quilted-fabric-api}, versioned
         * {@code <api>+<fabric api>-<minecraft>}.
         */
        QUILTED_FABRIC_API(
                LoaderId.QUILT,
                "Quilted Fabric API",
                "org.quiltmc.quilted-fabric-api",
                "quilted-fabric-api",
                "https://maven.quiltmc.org/repository/release/",
                "quilt/maven",
                '-');

        private final LoaderId loaderId;
        private final String displayName;
        private final String groupId;
        private final String artifactId;
        private final String mavenRoot;
        private final String sourceGroup;
        private final char minecraftSeparator;

        Kind(LoaderId loaderId, String displayName, String groupId, String artifactId,
                String mavenRoot, String sourceGroup, char minecraftSeparator) {
            this.loaderId = loaderId;
            this.displayName = displayName;
            this.groupId = groupId;
            this.artifactId = artifactId;
            this.mavenRoot = mavenRoot;
            this.sourceGroup = sourceGroup;
            this.minecraftSeparator = minecraftSeparator;
        }

        /** The loader whose checkbox controls this artifact. */
        public LoaderId loaderId() {
            return loaderId;
        }

        /** Human name of the artifact, for messages. */
        public String displayName() {
            return displayName;
        }

        /** Maven root that hosts the artifact. */
        public String mavenRoot() {
            return mavenRoot;
        }

        /** Group id handed to the source resolver to look up this Maven root. */
        public String sourceGroup() {
            return sourceGroup;
        }

        /** Path of the repository index, relative to the Maven root. */
        public String metadataPath() {
            // Both artifacts are published under their full coordinate, so the index
            // sits next to the version directories rather than beside the artifact id.
            return groupId.replace('.', '/') + '/' + artifactId + "/maven-metadata.xml";
        }

        /** Path of a published jar, relative to the Maven root. */
        String jarPath(String version) {
            return coordinate(version).mavenPath();
        }

        /** Path of the published sha1 sidecar, relative to the Maven root. */
        String sha1Path(String version) {
            return jarPath(version) + ".sha1";
        }

        /** Whether a published version belongs to the given Minecraft version. */
        boolean targets(String publishedVersion, String minecraftVersion) {
            if (publishedVersion == null || minecraftVersion == null) {
                return false;
            }
            int separator = publishedVersion.lastIndexOf(minecraftSeparator);
            if (separator < 0 || separator == publishedVersion.length() - 1) {
                return false;
            }
            return publishedVersion.substring(separator + 1).equals(minecraftVersion);
        }

        /** The Maven coordinate of a published version. */
        MavenCoordinates.Coordinate coordinate(String version) {
            return new MavenCoordinates.Coordinate(groupId, artifactId, version, null, "jar");
        }
    }

    /**
     * Resolves the newest published API version for a Minecraft version into the mod
     * file that should be downloaded.
     *
     * @param kind the companion artifact to install
     * @param minecraftVersion the Minecraft version the loader was chosen for
     * @param fetcher text fetcher for the repository index and the sha1 sidecar
     * @param metadata where this artifact's Maven root lives; choosing between the
     *     official host and a mirror is source policy and stays out of this class
     * @return the mod file to download, or an empty list when the artifact publishes
     *     no build for that Minecraft version
     */
    public static List<ManagedFile> resolve(
            Kind kind,
            String minecraftVersion,
            MetadataFetcher fetcher,
            LoaderMetaSource metadata) throws IOException {
        return resolve(kind, minecraftVersion, null, false, fetcher, metadata);
    }

    /**
     * Resolves the newest published API version for a Minecraft version, placing the
     * jar inside {@code versions/<versionId>/mods/} when {@code versionIsolation}
     * is enabled or {@code mods/} otherwise.
     */
    public static List<ManagedFile> resolve(
            Kind kind,
            String minecraftVersion,
            String versionId,
            boolean versionIsolation,
            MetadataFetcher fetcher,
            LoaderMetaSource metadata) throws IOException {

        String chosen = newestFor(kind, minecraftVersion, fetchPublishedVersions(kind, fetcher, metadata));
        if (chosen == null) {
            return List.of();
        }

        FileIntegrity integrity = integrityOf(kind, chosen, fetcher, metadata);
        String url = MavenCoordinates.artifactUrl(kind.mavenRoot(), kind.coordinate(chosen));
        String prefix = versionIsolation && versionId != null && !versionId.isBlank()
                ? "versions/" + versionId + "/mods/"
                : "mods/";
        String relativePath = prefix + kind.artifactId + "-" + chosen + ".jar";
        return List.of(new ManagedFile(relativePath, integrity, URI.create(url), false));
    }

    /**
     * Reads every published version of a companion artifact.
     *
     * <p>Exposed separately so the UI can decide whether to offer the checkbox:
     * asking "does this Minecraft version have an API build" must not force a
     * full resolve, and a caller that only needs the version list should not have to
     * pay for the sidecar fetch as well.
     *
     * @param kind the companion artifact
     * @param fetcher text fetcher for the repository index
     * @param metadata where the artifact's Maven root lives
     * @return every published version, in the order the index lists them
     */
    public static List<String> fetchPublishedVersions(
            Kind kind, MetadataFetcher fetcher, LoaderMetaSource metadata) throws IOException {
        String index = fetcher.fetchFirst(metadata, kind.metadataPath());
        return MavenMetadata.parseVersions(index, kind.displayName() + " versions");
    }

    /** Whether a published version belongs to the given Minecraft version. */
    public static boolean targets(Kind kind, String publishedVersion, String minecraftVersion) {
        return kind.targets(publishedVersion, minecraftVersion);
    }

    /**
     * Picks the newest published build for a Minecraft version, or {@code null} when
     * nothing matches.
     */
    private static String newestFor(Kind kind, String minecraftVersion, List<String> published) {
        String chosen = null;
        for (String candidate : published) {
            if (!kind.targets(candidate, minecraftVersion)) {
                continue;
            }
            if (chosen == null || compareVersions(candidate, chosen) > 0) {
                chosen = candidate;
            }
        }
        return chosen;
    }

    /**
     * Reads the {@code .sha1} sidecar published next to the jar.
     *
     * <p>A missing sidecar downgrades the file to unverifiable instead of failing the
     * install: the download layer re-downloads anything it cannot verify, so the cost
     * of a missing digest is traffic, not a corrupt jar.
     */
    private static FileIntegrity integrityOf(
            Kind kind,
            String version,
            MetadataFetcher fetcher,
            LoaderMetaSource metadata) {
        try {
            String body = fetcher.fetchFirst(metadata, kind.sha1Path(version));
            String sha1 = LoaderSupport.parseSidecarSha1(body);
            if (sha1.isEmpty()) {
                return FileIntegrity.UNKNOWN;
            }
            return FileIntegrity.ofSha1(-1, sha1);
        } catch (IOException e) {
            return FileIntegrity.UNKNOWN;
        }
    }

    /**
     * Orders published versions numerically, so {@code 0.92.10+1.20.1} sorts above
     * {@code 0.92.9+1.20.1}.
     *
     * <p>Plain string order gets this wrong often enough to matter: the newest API
     * build would look like {@code 0.92.9} and the user would be handed an old jar.
     */
    static int compareVersions(String left, String right) {
        String[] a = left.split("[^0-9]+");
        String[] b = right.split("[^0-9]+");
        int shared = Math.min(a.length, b.length);
        for (int i = 0; i < shared; i++) {
            if (a[i].isEmpty() || b[i].isEmpty()) {
                continue;
            }
            int comparison = Long.compare(Long.parseLong(a[i]), Long.parseLong(b[i]));
            if (comparison != 0) {
                return comparison;
            }
        }
        int lengthComparison = Integer.compare(a.length, b.length);
        if (lengthComparison != 0) {
            return lengthComparison;
        }
        return left.compareTo(right);
    }

    /** The kind that belongs to a loader, or {@code null} when it has none. */
    public static Kind forLoader(LoaderId loaderId) {
        for (Kind kind : Kind.values()) {
            if (kind.loaderId == loaderId) {
                return kind;
            }
        }
        return null;
    }
}
