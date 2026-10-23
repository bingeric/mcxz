package io.github.mcxz.app.source;

import io.github.mcxz.app.domain.DownloadSource;
import io.github.mcxz.app.domain.ResourceKind;
import java.net.URI;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Maps a request for a resource onto a concrete URL on a chosen source.
 *
 * <p>This is the only place in the codebase allowed to know that a mirror exists.
 * Loaders ask for "the profile for fabric 0.20.1 on 1.21.4" and get a URL; they
 * never see a hostname policy.
 *
 * <p>The mapping is <em>per-path-template</em>, never per-domain. Rewriting
 * {@code meta.fabricmc.net} wholesale would break any endpoint whose mirror
 * counterpart has a different shape, and mirrors do not all cover everything.
 */
public interface SourceResolver {

    /**
     * Candidate sources for a kind of resource, best first.
     *
     * @return at least the official source; empty only if the resolver knows
     *     nothing about that kind, which is a programming error
     */
    List<DownloadSource> sourcesFor(ResourceKind kind);

    /**
     * Resolves a logical request into a URL on a specific source.
     *
     * @param kind what is being fetched
     * @param source the source to use
     * @param logical the logical descriptor of the resource (see
     *     {@link ResourceRequest})
     * @return the URL, or empty when that source cannot serve this request. An
     *     empty result is <em>not</em> an error: the caller tries the next source.
     */
    Optional<URI> resolve(ResourceKind kind, DownloadSource source, ResourceRequest logical);

    /**
     * Re-targets an absolute URL that came from vendor metadata onto another source.
     *
     * <p>Version JSONs from Mojang and from loaders carry fully qualified URLs. To
     * use a mirror we have to rewrite them, and the only safe way to do that is to
     * match a <em>verified prefix</em> and refuse anything else. A URL that we do
     * not recognise is returned as-is by the caller, never guessed at.
     *
     * @param absolute an absolute URL taken from vendor metadata
     * @param source the source we would prefer
     * @return the rewritten URL, or empty when this source has no verified route
     *     for that prefix
     */
    Optional<URI> retarget(URI absolute, DownloadSource source);

    /**
     * Whether the vendor's own host should be tried <em>before</em> any mirror for
     * this URL.
     *
     * <p>Mirrors are preferred by default: they are the reason an install works at
     * all on networks where the vendor hosts are blocked. But a mirror is not
     * automatically faster, and one measured route is dramatically slower — the
     * BMCLAPI asset route answers with a redirect to a download node that served
     * 2.5 files/s against 26.5 files/s from {@code resources.download.minecraft.net}
     * on the same machine, with one failure in sixty. Asset objects are also the
     * bulk of an install (thousands of small files), so putting that route first
     * turns a two-minute download into a half-hour one.
     *
     * <p>Keeping this decision here rather than in the download engine means the
     * engine still knows nothing about hosts.
     *
     * @param absolute an absolute URL taken from vendor metadata
     * @return {@code true} when the official host should be tried first
     */
    default boolean preferOfficialFirst(URI absolute) {
        return false;
    }

    /**
     * All sources this resolver knows about, in priority order.
     */
    List<DownloadSource> allSources();

    /**
     * Whether vendor URLs may be re-pointed at a mirror.
     *
     * <p>A user who asked for official sources only must not be silently routed
     * through a mirror, so the download path consults this before calling
     * {@link #retarget}. It is separate from {@link #sourcesFor} because metadata
     * downloads go through a different lookup than payload downloads.
     */
    default boolean useMirrors() {
        return true;
    }

    /**
     * Whether a mirror must be tried before the vendor host, regardless of the
     * per-route measurements in {@link #preferOfficialFirst}.
     *
     * <p>This is an explicit user choice, so it overrides the route policy: a
     * user who picked "mirror first" because the official hosts are blocked at
     * their network should not be sent to the official CDN first for assets
     * because that route happens to be faster elsewhere.
     */
    default boolean preferMirrorFirst() {
        return false;
    }

    /**
     * The user-visible mode this resolver implements.
     *
     * <p>Exposed so the UI and the settings layer can round-trip one enum rather
     * than maintain their own copy of these three rules.
     */
    default io.github.mcxz.app.domain.SourceMode mode() {
        return useMirrors()
                ? io.github.mcxz.app.domain.SourceMode.AUTO
                : io.github.mcxz.app.domain.SourceMode.OFFICIAL_FIRST;
    }

    /**
     * A logical resource, independent of any host.
     *
     * @param group a coarse family such as {@code "minecraft"} or {@code "fabric"}
     * @param path the path within that family, using {@code /} separators
     * @param sha1 expected SHA-1 when known, else empty
     */
    record ResourceRequest(String group, String path, String sha1) {
        public ResourceRequest {
            java.util.Objects.requireNonNull(group, "group");
            java.util.Objects.requireNonNull(path, "path");
            sha1 = sha1 == null ? "" : sha1;
            if (path.startsWith("/")) {
                throw new IllegalArgumentException("path must not start with '/': " + path);
            }
        }

        public static ResourceRequest of(String group, String path) {
            return new ResourceRequest(group, path, "");
        }
    }

    /** Convenience for a mirror's supported-kind set. */
    static Set<ResourceKind> kinds(ResourceKind... kinds) {
        EnumSet<ResourceKind> set = EnumSet.noneOf(ResourceKind.class);
        set.addAll(java.util.Arrays.asList(kinds));
        return set;
    }
}
