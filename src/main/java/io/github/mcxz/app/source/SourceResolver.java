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
