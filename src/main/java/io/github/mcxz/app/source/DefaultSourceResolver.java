package io.github.mcxz.app.source;

import io.github.mcxz.app.i18n.Messages;

import io.github.mcxz.app.domain.DownloadSource;
import io.github.mcxz.app.domain.ResourceKind;
import java.net.URI;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The default source catalogue: official Mojang as primary, BMCLAPI as an
 * opt-in accelerator for the paths that have been verified to work.
 *
 * <h2>What is mirrored, and what is not</h2>
 *
 * <p>Only endpoints listed in {@link #MIRROR_ROUTES} are ever rewritten. Each
 * entry was verified against the real service during development; anything not
 * listed falls back to the official host rather than to a guessed URL. This is
 * the concrete implementation of "no unconditional domain substitution".
 *
 * <p>Known-unavailable mirror routes are recorded in {@link #KNOWN_GAPS} so that
 * nobody re-adds them thinking they are merely unimplemented.
 */
public final class DefaultSourceResolver implements SourceResolver {

    /** Official Mojang endpoints. */
    public static final DownloadSource MOJANG = new DownloadSource(
            "mojang",
            Messages.get("source.mojang"),
            URI.create("https://piston-meta.mojang.com/"),
            SourceResolver.kinds(
                    ResourceKind.VERSION_MANIFEST,
                    ResourceKind.VERSION_JSON,
                    ResourceKind.CLIENT_JAR),
            0,
            false);

    /** Official Mojang asset CDN, kept separate because it is a different host. */
    public static final DownloadSource MOJANG_RESOURCES = new DownloadSource(
            "mojang-resources",
            Messages.get("source.mojangResources"),
            URI.create("https://resources.download.minecraft.net/"),
            SourceResolver.kinds(ResourceKind.ASSET),
            0,
            false);

    /** BMCLAPI mirror. Only the routes in {@link #MIRROR_ROUTES} use it. */
    public static final DownloadSource BMCLAPI = new DownloadSource(
            "bmclapi",
            Messages.get("source.bmclapi"),
            URI.create("https://bmclapi2.bangbang93.com/"),
            SourceResolver.kinds(
                    ResourceKind.VERSION_MANIFEST,
                    ResourceKind.VERSION_JSON,
                    ResourceKind.ASSET,
                    ResourceKind.LIBRARY,
                    ResourceKind.CLIENT_JAR,
                    ResourceKind.LOADER_METADATA,
                    ResourceKind.LOADER_INSTALLER),
            10,
            true);

    /** Official Fabric metadata. */
    public static final DownloadSource FABRIC_OFFICIAL = new DownloadSource(
            "fabric-official",
            Messages.get("source.fabricOfficial"),
            URI.create("https://meta.fabricmc.net/"),
            SourceResolver.kinds(ResourceKind.LOADER_METADATA),
            0,
            false);

    /** Official Quilt metadata. */
    public static final DownloadSource QUILT_OFFICIAL = new DownloadSource(
            "quilt-official",
            Messages.get("source.quiltOfficial"),
            URI.create("https://meta.quiltmc.org/"),
            SourceResolver.kinds(ResourceKind.LOADER_METADATA),
            0,
            false);

    /**
     * Official Fabric Maven, where the Fabric API mod is published.
     *
     * <p>Separate from {@link #FABRIC_OFFICIAL} because that one is the metadata
     * service on {@code meta.fabricmc.net} while this is the artifact repository on
     * {@code maven.fabricmc.net}: different hosts, different layouts.
     */
    public static final DownloadSource FABRIC_MAVEN = new DownloadSource(
            "fabric-maven",
            Messages.get("source.fabricMaven"),
            URI.create("https://maven.fabricmc.net/"),
            SourceResolver.kinds(ResourceKind.LOADER_METADATA, ResourceKind.LIBRARY),
            0,
            false);

    /**
     * Official Quilt Maven, where Quilted Fabric API is published.
     *
     * <p>No mirror serves this artifact: BMCLAPI answers 404 for the whole
     * {@code org/quiltmc} tree and CreeperHost does the same, so the official host is
     * the only route and is used directly.
     */
    public static final DownloadSource QUILT_MAVEN = new DownloadSource(
            "quilt-maven",
            Messages.get("source.quiltMaven"),
            URI.create("https://maven.quiltmc.org/repository/release/"),
            SourceResolver.kinds(ResourceKind.LOADER_METADATA, ResourceKind.LIBRARY),
            0,
            false);

    /** Official Forge Maven. Slow from some networks but authoritative. */
    public static final DownloadSource FORGE_OFFICIAL = new DownloadSource(
            "forge-official",
            Messages.get("source.forgeOfficial"),
            URI.create("https://maven.minecraftforge.net/"),
            SourceResolver.kinds(
                    ResourceKind.LOADER_METADATA,
                    ResourceKind.LOADER_INSTALLER,
                    ResourceKind.LIBRARY),
            0,
            false);

    /** Official NeoForged Maven. */
    public static final DownloadSource NEOFORGE_OFFICIAL = new DownloadSource(
            "neoforge-official",
            Messages.get("source.neoforgeOfficial"),
            URI.create("https://maven.neoforged.net/releases/"),
            SourceResolver.kinds(
                    ResourceKind.LOADER_METADATA,
                    ResourceKind.LOADER_INSTALLER,
                    ResourceKind.LIBRARY),
            0,
            false);

    /**
     * Verified mirror routes: {@code group/path-prefix -> mirror path}.
     *
     * <p>Each key is a logical resource family. The value is the path that BMCLAPI
     * serves that family at. Prefix matching is intentional: the trailing portion
     * of a request is appended verbatim.
     */
    private static final Map<String, String> MIRROR_ROUTES = new LinkedHashMap<>();

    /**
     * Mirror routes that were tested and found unavailable. Kept as documentation
     * so they are not re-added by mistake; nothing reads this at runtime.
     */
    public static final Map<String, String> KNOWN_GAPS = Map.of(
            "quilt-meta",
            "bmclapi2 /quilt-meta/v3/... returns 404 COMMON_NO_SUCH_OBJECT as of 2026-10; "
                    + "use https://meta.quiltmc.org directly",
            "neoforge-meta",
            "bmclapi2 /neoforge/minecraft/{ver} returns 404; the NeoForge Maven index is "
                    + "reachable through maven.creeperhost.net instead",
            "bmcl-maven",
            "bmclapi2 /maven/net/neoforged/... returns 404; Forge under /maven/ does work",
            "assets-root",
            "bmclapi2 /assets/{first2}/{rest} answers 302 to a download node that returns 200; "
                    + "measured 2.5 files/s and 1 failure in 60 against 26.5 files/s and 0 failures "
                    + "on resources.download.minecraft.net from the same network, so the mirror is "
                    + "the fallback and not the preferred host for asset objects");

    static {
        MIRROR_ROUTES.put("minecraft/manifest", "mc/game/version_manifest_v2.json");
        MIRROR_ROUTES.put("minecraft/version-json", "version/{0}/json");
        MIRROR_ROUTES.put("fabric/meta", "fabric-meta");
        MIRROR_ROUTES.put("forge/meta", "forge");
        MIRROR_ROUTES.put("forge/maven", "maven");
        MIRROR_ROUTES.put("minecraft/asset", "assets");
        MIRROR_ROUTES.put("minecraft/library", "maven");
    }

    /**
     * Verified URL prefixes that can be re-pointed at a mirror, and their
     * replacements.
     *
     * <p>Each entry was probed against the live mirror. Only exact prefixes are
     * matched; everything else is left alone, which is why a library URL that
     * points at an unknown Maven host still works when the mirror is enabled.
     */
    private static final Map<String, String[]> RETARGET_RULES = new LinkedHashMap<>();

    static {
        // Mojang's asset CDN uses a two-character shard directory that BMCLAPI
        // serves verbatim under /assets.
        RETARGET_RULES.put("https://resources.download.minecraft.net/",
                new String[] {"https://bmclapi2.bangbang93.com/assets/"});
        // Libraries on Mojang's CDN are pure Maven paths under /maven.
        RETARGET_RULES.put("https://libraries.minecraft.net/",
                new String[] {"https://bmclapi2.bangbang93.com/maven/"});
        // Forge Maven: verified for forge artifacts and their transitive deps.
        RETARGET_RULES.put("https://maven.minecraftforge.net/",
                new String[] {"https://bmclapi2.bangbang93.com/maven/"});
        // Fabric Maven: the official host is frequently unreachable from some
        // networks while the mirror serves the same Maven layout. Verified for
        // fabric-loader, intermediary, sponge-mixin and org/ow2/asm.
        RETARGET_RULES.put("https://maven.fabricmc.net/",
                new String[] {"https://bmclapi2.bangbang93.com/maven/"});
        // Quilt Maven: verified for org/quiltmc/quilt-loader, hashed and
        // quilt-json5. Quilt's metadata itself is NOT mirrored (the /quilt-meta
        // route 404s), but the artifact repository is.
        RETARGET_RULES.put("https://maven.quiltmc.org/repository/release/",
                new String[] {"https://bmclapi2.bangbang93.com/maven/"});
        // Piston metadata is served under /version/{id}/json, a different shape,
        // so it is handled by resolve() rather than by prefix substitution.
    }

    private volatile io.github.mcxz.app.domain.SourceMode mode;
    private final Map<ResourceKind, List<DownloadSource>> byKind = new EnumMap<>(ResourceKind.class);

    /** Creates a resolver that prefers official sources everywhere. */
    public static DefaultSourceResolver officialOnly() {
        return new DefaultSourceResolver(io.github.mcxz.app.domain.SourceMode.OFFICIAL_FIRST);
    }

    /** Creates a resolver that uses the mirror for verified routes only. */
    public static DefaultSourceResolver withMirror() {
        return new DefaultSourceResolver(io.github.mcxz.app.domain.SourceMode.AUTO);
    }

    /** Creates a resolver for an explicit user-visible mode. */
    public static DefaultSourceResolver forMode(io.github.mcxz.app.domain.SourceMode mode) {
        return new DefaultSourceResolver(
                mode == null ? io.github.mcxz.app.domain.SourceMode.AUTO : mode);
    }

    private DefaultSourceResolver(io.github.mcxz.app.domain.SourceMode mode) {
        this.mode = mode;
        register(ResourceKind.VERSION_MANIFEST, MOJANG, BMCLAPI);
        register(ResourceKind.VERSION_JSON, MOJANG, BMCLAPI);
        register(ResourceKind.CLIENT_JAR, MOJANG, BMCLAPI);
        register(ResourceKind.ASSET, MOJANG_RESOURCES, BMCLAPI);
        register(ResourceKind.LOADER_METADATA, FABRIC_OFFICIAL, QUILT_OFFICIAL,
                FORGE_OFFICIAL, NEOFORGE_OFFICIAL, CREEPERHOST, BMCLAPI);
        register(ResourceKind.LOADER_INSTALLER, FORGE_OFFICIAL, NEOFORGE_OFFICIAL,
                CREEPERHOST, BMCLAPI);
        register(ResourceKind.LIBRARY, FABRIC_MAVEN, QUILT_MAVEN, FORGE_OFFICIAL,
                NEOFORGE_OFFICIAL, CREEPERHOST, BMCLAPI);
    }

    private void register(ResourceKind kind, DownloadSource... sources) {
        byKind.put(kind, List.of(sources));
    }

    public boolean isMirrorEnabled() {
        return mode != io.github.mcxz.app.domain.SourceMode.OFFICIAL_FIRST;
    }

    /** The mode this resolver was built for. */
    public io.github.mcxz.app.domain.SourceMode mode() {
        return mode;
    }

    /**
     * Changes the mode for every request made from now on.
     *
     * <p>The resolver is shared by the download engine, the metadata service and
     * every loader provider, so re-creating it would mean rebuilding the whole
     * application context. Re-pointing one volatile field is what makes the
     * setting changeable while the window is open.
     */
    public void setMode(io.github.mcxz.app.domain.SourceMode newMode) {
        this.mode = newMode == null ? io.github.mcxz.app.domain.SourceMode.AUTO : newMode;
    }

    @Override
    public boolean useMirrors() {
        return isMirrorEnabled();
    }

    /**
     * "Mirror first" is an explicit user choice, so it wins over the measured
     * per-route preference in {@link #preferOfficialFirst}.
     */
    @Override
    public boolean preferMirrorFirst() {
        return mode == io.github.mcxz.app.domain.SourceMode.MIRROR_FIRST;
    }

    @Override
    public List<DownloadSource> sourcesFor(ResourceKind kind) {
        List<DownloadSource> sources = byKind.get(kind);
        if (sources == null) {
            throw new IllegalArgumentException("no sources registered for " + kind);
        }
        if (isMirrorEnabled()) {
            return sources;
        }
        return sources.stream()
                .filter(DownloadSource::isOfficial)
                .toList();
    }

    @Override
    public List<DownloadSource> allSources() {
        return List.of(MOJANG, MOJANG_RESOURCES, FABRIC_OFFICIAL, QUILT_OFFICIAL,
                FABRIC_MAVEN, QUILT_MAVEN, FORGE_OFFICIAL, NEOFORGE_OFFICIAL,
                CREEPERHOST, BMCLAPI);
    }

    @Override
    public Optional<URI> resolve(
            ResourceKind kind, DownloadSource source, ResourceRequest logical) {
        if (!source.serves(kind)) {
            return Optional.empty();
        }
        String group = logical.group();
        if (source == MOJANG) {
            return switch (group) {
                case "minecraft/manifest" -> Optional.of(
                        URI.create("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"));
                case "minecraft/piston" -> Optional.of(
                        URI.create("https://piston-meta.mojang.com/" + logical.path()));
                default -> Optional.empty();
            };
        }
        if (source == MOJANG_RESOURCES) {
            return group.equals("minecraft/asset")
                    ? Optional.of(URI.create(
                            "https://resources.download.minecraft.net/" + logical.path()))
                    : Optional.empty();
        }
        if (source == FABRIC_OFFICIAL) {
            return group.equals("fabric/meta")
                    ? Optional.of(URI.create("https://meta.fabricmc.net/" + logical.path()))
                    : Optional.empty();
        }
        if (source == QUILT_OFFICIAL) {
            return group.equals("quilt/meta")
                    ? Optional.of(URI.create("https://meta.quiltmc.org/" + logical.path()))
                    : Optional.empty();
        }
        if (source == FABRIC_MAVEN) {
            return group.equals("fabric/maven")
                    ? Optional.of(URI.create("https://maven.fabricmc.net/" + logical.path()))
                    : Optional.empty();
        }
        if (source == QUILT_MAVEN) {
            return group.equals("quilt/maven")
                    ? Optional.of(URI.create(
                            "https://maven.quiltmc.org/repository/release/" + logical.path()))
                    : Optional.empty();
        }
        if (source == FORGE_OFFICIAL) {
            return group.startsWith("forge/")
                    ? Optional.of(URI.create("https://maven.minecraftforge.net/" + logical.path()))
                    : Optional.empty();
        }
        if (source == NEOFORGE_OFFICIAL) {
            return group.startsWith("neoforge/")
                    ? Optional.of(URI.create("https://maven.neoforged.net/releases/" + logical.path()))
                    : Optional.empty();
        }
        if (source == CREEPERHOST) {
            // A generic Maven proxy. It answers for both loader families, which is
            // what makes Forge and NeoForge metadata reachable on networks where
            // the vendor Maven hosts are poisoned: measured, the NeoForged host
            // resolves to an unrelated address and times out, while this proxy
            // serves the same paths.
            return group.equals("forge/maven") || group.equals("neoforge/maven")
                    || group.equals("fabric/maven")
                    ? Optional.of(URI.create("https://maven.creeperhost.net/" + logical.path()))
                    : Optional.empty();
        }
        if (source == BMCLAPI) {
            return resolveMirror(group, logical.path());
        }
        return Optional.empty();
    }

    /**
     * Builds a BMCLAPI URL, but only for a route that is known to exist.
     *
     * <p>The {@code version-json} route is special: BMCLAPI serves it as
     * {@code version/{id}/json} rather than at the piston path, so the version id
     * has to be recovered from the request path.
     */
    private Optional<URI> resolveMirror(String group, String path) {
        if ("minecraft/version-json".equals(group)) {
            // path is "version/{id}.json"
            String name = path.startsWith("version/") ? path.substring("version/".length()) : path;
            if (name.endsWith(".json")) {
                name = name.substring(0, name.length() - ".json".length());
            }
            return Optional.of(URI.create(
                    "https://bmclapi2.bangbang93.com/version/" + name + "/json"));
        }
        String route = MIRROR_ROUTES.get(group);
        if (route == null) {
            // Not a verified mirror route: refuse rather than guess a URL shape.
            return Optional.empty();
        }
        String tail = path;
        if (group.equals("fabric/meta")) {
            // Requests look like "v2/versions/loader/..." and the mirror serves the
            // same tail under fabric-meta.
            tail = path;
        } else if (group.equals("forge/meta")) {
            // Requests look like "minecraft/1.20.1"; mirror serves forge/minecraft/1.20.1.
            tail = path;
        } else if (group.equals("forge/maven")) {
            tail = path;
        } else if (group.equals("minecraft/library")) {
            tail = path;
        } else if (group.equals("minecraft/asset")) {
            tail = path;
        } else if (group.equals("minecraft/manifest")) {
            tail = "";
        }
        String base = "https://bmclapi2.bangbang93.com/" + route;
        return Optional.of(URI.create(tail.isEmpty() ? base : base + "/" + tail));
    }

    @Override
    public Optional<URI> retarget(URI absolute, DownloadSource source) {
        if (absolute == null || source == null) {
            return Optional.empty();
        }
        String url = absolute.toString();
        if (source == BMCLAPI) {
            for (Map.Entry<String, String[]> rule : RETARGET_RULES.entrySet()) {
                String prefix = rule.getKey();
                if (url.startsWith(prefix)) {
                    String replacement = rule.getValue()[0];
                    return Optional.of(URI.create(replacement + url.substring(prefix.length())));
                }
            }
        }
        if (source == CREEPERHOST) {
            for (Map.Entry<String, String> rule : CREEPERHOST_ROUTES.entrySet()) {
                String prefix = rule.getKey();
                if (url.startsWith(prefix)) {
                    return Optional.of(URI.create(rule.getValue() + url.substring(prefix.length())));
                }
            }
        }
        return Optional.empty();
    }

    @Override
    public boolean preferOfficialFirst(URI absolute) {
        if (absolute == null) {
            return false;
        }
        // Asset objects are the bulk of an install and the one route where the
        // mirror measured an order of magnitude slower, so the vendor CDN wins
        // that race. The mirror stays in the candidate list as a fallback for
        // networks where the CDN is the blocked side.
        return absolute.toString().startsWith("https://resources.download.minecraft.net/");
    }

    /**
     * A general Maven proxy, used because the NeoForged Maven host resolves to an
     * unrelated address on some networks and simply times out there.
     *
     * <p>Empirically this proxy mirrors {@code net/neoforged}, {@code net/minecraftforge},
     * {@code com/mojang} and {@code net/fabricmc} but returns 404 for
     * {@code org/quiltmc}, so the Quilt route is deliberately absent.
     */
    public static final DownloadSource CREEPERHOST = new DownloadSource(
            "creeperhost",
            Messages.get("source.creeperhost"),
            URI.create("https://maven.creeperhost.net/"),
            SourceResolver.kinds(
                    ResourceKind.LOADER_METADATA,
                    ResourceKind.LOADER_INSTALLER,
                    ResourceKind.LIBRARY),
            20,
            true);

    /** Verified prefixes on CreeperHost, mapped onto its Maven root. */
    private static final Map<String, String> CREEPERHOST_ROUTES = new LinkedHashMap<>();

    static {
        CREEPERHOST_ROUTES.put("https://maven.neoforged.net/releases/",
                "https://maven.creeperhost.net/");
        CREEPERHOST_ROUTES.put("https://maven.minecraftforge.net/",
                "https://maven.creeperhost.net/");
        CREEPERHOST_ROUTES.put("https://libraries.minecraft.net/",
                "https://maven.creeperhost.net/");
        // The Fabric API mod lives on maven.fabricmc.net, which measured 12s for a
        // 2 MB jar from this network while this proxy answered the same artifact in
        // 3.5s. Quilt is absent on purpose: the proxy 404s all of org/quiltmc.
        CREEPERHOST_ROUTES.put("https://maven.fabricmc.net/",
                "https://maven.creeperhost.net/");
    }

    /** Groups that the mirror can serve, for documentation and tests. */
    public static Map<String, String> mirrorRoutes() {
        return java.util.Collections.unmodifiableMap(new TreeMap<>(MIRROR_ROUTES));
    }
}
