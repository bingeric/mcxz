package io.github.mcxz.app.loader;

import java.net.URI;
import java.util.List;

/**
 * Supplies the candidate URLs for a loader's metadata documents.
 *
 * <p>Loaders must not know that mirrors exist: a provider asks for
 * {@code "v2/versions/loader/1.21.4"} and gets a list of URLs in preference
 * order. The implementation lives in the application layer and delegates to
 * {@code app.source}, which is the only place allowed to hold mirror policy.
 *
 * <p>Returning several candidates is what makes a mirror usable without making
 * it mandatory: if the mirror does not serve the document the next candidate is
 * tried, and the official host is always among them.
 */
@FunctionalInterface
public interface LoaderMetaSource {

    /**
     * Candidate URLs for a document relative to this loader's metadata root.
     *
     * @param relativePath path below the metadata root, e.g.
     *     {@code "v2/versions/loader/1.21.4"}; never starts with {@code /}
     * @return at least one candidate; empty means the loader cannot be reached at
     *     all, which the caller reports as a metadata error rather than a crash
     */
    List<URI> endpoints(String relativePath);

    /** A source that only ever serves one root, for tests and offline use. */
    static LoaderMetaSource single(URI root) {
        String base = root.toString().endsWith("/") ? root.toString() : root + "/";
        return relativePath -> List.of(URI.create(base + relativePath));
    }
}
