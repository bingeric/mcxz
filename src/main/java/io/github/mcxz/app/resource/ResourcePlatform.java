package io.github.mcxz.app.resource;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.LoaderId;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Abstraction over a community resource platform (Modrinth, CurseForge, ...).
 *
 * <p>Keeps platform-specific HTTP endpoints and JSON schemas out of the UI and
 * application layer so additional platforms can be plugged in without changing
 * callers.
 */
public interface ResourcePlatform {

    PlatformId id();

    boolean isAvailable();

    /** Resource bundle key explaining why the platform is unavailable, or empty when available. */
    String unavailableReasonKey();

    SearchResult search(SearchQuery query) throws PlatformException;

    ResourceProject getProject(String projectId) throws PlatformException;

    /** Batch-fetches projects by ID to minimize network round-trips when resolving dependencies. */
    Map<String, ResourceProject> getProjects(List<String> projectIds) throws PlatformException;

    List<ResourceVersion> listVersions(String projectId, String minecraftVersion, LoaderId loader)
            throws PlatformException;

    ResourceVersion getVersion(String versionId) throws PlatformException;

    /** Drops any in-memory session cache held by this platform. */
    default void invalidateCache() {
    }

    /** Query parameters for {@link #search(SearchQuery)}. */
    record SearchQuery(
            String query,
            ResourceType resourceType,
            String minecraftVersion,
            LoaderId loader,
            SortOrder sort,
            int offset,
            int limit) {

        public SearchQuery {
            query = query == null ? "" : query.trim();
            resourceType = resourceType == null ? ResourceType.MOD : resourceType;
            minecraftVersion = minecraftVersion == null ? "" : minecraftVersion.trim();
            sort = sort == null ? SortOrder.RELEVANCE : sort;
            offset = Math.max(0, offset);
            limit = Math.max(1, Math.min(50, limit));
        }
    }

    /** One page of search hits. */
    record SearchResult(List<ResourceProject> hits, int offset, int limit, int totalHits) {
        public SearchResult {
            hits = hits == null ? List.of() : List.copyOf(hits);
            offset = Math.max(0, offset);
            limit = Math.max(1, limit);
            totalHits = Math.max(hits.size(), totalHits);
        }

        public boolean hasPrevious() {
            return offset > 0;
        }

        public boolean hasNext() {
            return offset + hits.size() < totalHits;
        }
    }

    /** Checked exception carrying a typed {@link AppError} for the UI. */
    final class PlatformException extends Exception {
        private final AppError error;

        public PlatformException(AppError error) {
            super(error.describe(io.github.mcxz.app.i18n.Messages.ENGLISH));
            this.error = Objects.requireNonNull(error, "error");
        }

        public AppError error() {
            return error;
        }
    }
}
