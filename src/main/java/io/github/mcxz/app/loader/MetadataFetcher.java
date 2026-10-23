package io.github.mcxz.app.loader;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.download.HttpFetcher;
import java.io.IOException;
import java.net.URI;

/**
 * Fetches loader metadata as text.
 *
 * <p>Loaders declare {@link IOException} because that is what a metadata fetch
 * failure looks like to them; this adapter keeps the typed {@link AppError} so
 * the application layer can still decide whether the failure is retryable.
 */
@FunctionalInterface
public interface MetadataFetcher {

    /**
     * Fetches one document.
     *
     * @throws IOException carrying an {@link AppError} in its cause chain when the
     *     fetch fails; loaders are not expected to distinguish failure kinds
     */
    String fetch(URI uri) throws IOException;

    /**
     * Fetches the first of several candidate URLs that works.
     *
     * <p>Candidate lists exist because a mirror may be preferred but still lack a
     * document. Failing over to the official host is not an error; only a total
     * failure is.
     *
     * @param source supplies the candidates
     * @param relativePath the document path below the loader's metadata root
     * @throws IOException from the last candidate when all of them fail
     */
    default String fetchFirst(LoaderMetaSource source, String relativePath) throws IOException {
        java.util.List<URI> candidates = source.endpoints(relativePath);
        if (candidates.isEmpty()) {
            throw new MetadataIOException(
                    "no endpoint for " + relativePath,
                    new AppError(io.github.mcxz.app.domain.ErrorType.NOT_FOUND,
                            "err.metadata.noSource", relativePath, null));
        }
        IOException last = null;
        for (URI candidate : candidates) {
            try {
                return fetch(candidate);
            } catch (IOException e) {
                last = e;
            }
        }
        throw last == null
                ? new MetadataIOException("no candidate succeeded for " + relativePath, null)
                : last;
    }

    /** Adapts a real HTTP fetcher, attaching the typed error to the exception. */
    static MetadataFetcher of(HttpFetcher fetcher) {
        return uri -> {
            HttpFetcher.FetchResult result = fetcher.fetchText(uri);
            if (result.ok()) {
                return result.text();
            }
            AppError error = result.error() == null
                    ? new AppError(io.github.mcxz.app.domain.ErrorType.INTERNAL_ERROR,
                            "err.metadata.fetchFailed", java.util.List.<Object>of(uri.toString()), null, null)
                    : result.error();
            MetadataIOException failure = new MetadataIOException(
                    error.describe(io.github.mcxz.app.i18n.Messages.ENGLISH) + " (" + uri + ")", error);
            throw failure;
        };
    }

    /** An {@link IOException} that also carries the typed domain error. */
    final class MetadataIOException extends IOException {
        private static final long serialVersionUID = 1L;
        private final AppError error;

        public MetadataIOException(String message, AppError error) {
            super(message, error == null ? null : error.cause());
            this.error = error;
        }

        public AppError error() {
            return error;
        }
    }
}
