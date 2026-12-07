package io.github.mcxz.app.resource;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.LoaderId;
import java.util.List;
import java.util.Map;

/**
 * CurseForge platform placeholder implementing the shared {@link ResourcePlatform}
 * contract.
 *
 * <p>CurseForge's official v1 API requires an {@code x-api-key} issued by
 * CurseForge for Studios. In this phase MCXZ ships Modrinth (keyless) out of the
 * box and keeps CurseForge behind the same interface so a future release can
 * enable full CurseForge browsing without touching the UI or installer layers.
 */
public final class CurseForgePlatform implements ResourcePlatform {

    @Override
    public PlatformId id() {
        return PlatformId.CURSEFORGE;
    }

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public String unavailableReasonKey() {
        return "resource.curseforge.unavailable";
    }

    @Override
    public SearchResult search(SearchQuery query) throws PlatformException {
        throw unavailable();
    }

    @Override
    public ResourceProject getProject(String projectId) throws PlatformException {
        throw unavailable();
    }

    @Override
    public Map<String, ResourceProject> getProjects(List<String> projectIds) throws PlatformException {
        throw unavailable();
    }

    @Override
    public List<ResourceVersion> listVersions(
            String projectId, String minecraftVersion, LoaderId loader) throws PlatformException {
        throw unavailable();
    }

    @Override
    public ResourceVersion getVersion(String versionId) throws PlatformException {
        throw unavailable();
    }

    private PlatformException unavailable() {
        return new PlatformException(new AppError(
                ErrorType.NOT_FOUND,
                unavailableReasonKey(),
                "CurseForge API key is not configured"));
    }
}
