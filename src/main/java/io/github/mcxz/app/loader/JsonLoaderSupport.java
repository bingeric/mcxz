package io.github.mcxz.app.loader;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.domain.Note;
import io.github.mcxz.app.i18n.Messages;
import io.github.mcxz.app.metadata.MetadataMapper;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;

/**
 * Shared metadata listing, companion-API probing, and profile preparation for
 * JSON-based loaders (Fabric and Quilt).
 */
public final class JsonLoaderSupport {

    private JsonLoaderSupport() {
    }

    public static List<LoaderVersion> listVersions(
            LoaderId loaderId,
            String displayName,
            MetadataFetcher fetcher,
            LoaderMetaSource metaSource,
            String apiPrefix,
            String minecraftVersion,
            BiPredicate<JsonNode, String> stabilityCheck)
            throws IOException {
        String path = apiPrefix + "versions/loader/" + urlSegment(minecraftVersion);
        String body = fetcher.fetchFirst(metaSource, path);
        JsonNode root;
        try {
            root = MetadataMapper.readTree(body, displayName + " loader list");
        } catch (MetadataMapper.MetadataException e) {
            throw new IOException(Messages.english("err.profile.versionsNotJson", displayName), e);
        }
        if (!root.isArray()) {
            throw new IOException(Messages.english("err.profile.versionsNotArray", displayName));
        }
        List<LoaderVersion> versions = new ArrayList<>();
        for (JsonNode entry : root) {
            JsonNode loader = entry.get("loader");
            if (loader == null || !loader.isObject()) {
                continue;
            }
            String version = MetadataMapper.optionalText(loader, "version", "");
            if (version.isBlank()) {
                continue;
            }
            boolean stable = stabilityCheck.test(loader, version);
            versions.add(new LoaderVersion(loaderId, version, version, stable, List.of(minecraftVersion)));
        }
        return versions;
    }

    public static boolean hasCompanionApiFor(
            CompanionApi.Kind kind,
            MetadataFetcher fetcher,
            LoaderMetaSource apiSource,
            String minecraftVersion) {
        if (apiSource == null) {
            return false;
        }
        try {
            return CompanionApi.fetchPublishedVersions(kind, fetcher, apiSource)
                    .stream()
                    .anyMatch(version -> CompanionApi.targets(kind, version, minecraftVersion));
        } catch (IOException e) {
            return false;
        }
    }

    public static LoaderProvider.LoaderAddition prepareProfile(
            String displayName,
            CompanionApi.Kind companionKind,
            MetadataFetcher fetcher,
            LoaderMetaSource metaSource,
            LoaderMetaSource apiSource,
            String apiPrefix,
            String minecraftVersion,
            String loaderVersion,
            String versionId,
            LoaderOptions options)
            throws IOException {

        String path = apiPrefix + "versions/loader/" + urlSegment(minecraftVersion)
                + "/" + urlSegment(loaderVersion) + "/profile/json";
        String body = fetcher.fetchFirst(metaSource, path);

        JsonNode root;
        try {
            root = MetadataMapper.readTree(body, displayName + " profile");
        } catch (MetadataMapper.MetadataException e) {
            throw new IOException(Messages.english("err.profile.notJson", displayName), e);
        }
        if (!root.isObject()) {
            throw new IOException(Messages.english("err.profile.notObject", displayName));
        }
        String inherits = MetadataMapper.optionalText(root, "inheritsFrom", "");
        if (inherits.isBlank()) {
            throw new IOException(Messages.english("err.profile.noInheritsFrom", displayName));
        }
        if (!inherits.equals(minecraftVersion)) {
            throw new IOException(Messages.english(
                    "err.profile.mcMismatch", displayName, inherits, minecraftVersion));
        }
        String mainClass = MetadataMapper.optionalText(root, "mainClass", "");
        if (mainClass.isBlank()) {
            throw new IOException(Messages.english("err.profile.noMainClass", displayName));
        }

        ProfileLibraries.Result libraries = ProfileLibraries.read(
                root.get("libraries"), "the " + displayName + " launch configuration");
        List<ManagedFile> files = new ArrayList<>(libraries.files());
        if (options != null && options.includeApi() && apiSource != null) {
            files.addAll(CompanionApi.resolve(
                    companionKind,
                    minecraftVersion,
                    versionId,
                    options.versionIsolation(),
                    fetcher,
                    apiSource));
        }

        String profileText = LoaderSupport.withNormalizedProfileId(body, versionId);
        List<InstallPlan.InstallStep> steps = List.of(new InstallPlan.WriteTextStep(
                "versions/" + versionId + "/" + versionId + ".json",
                profileText,
                Note.of("step.writeLoaderJson", displayName)));
        return new LoaderProvider.LoaderAddition(files, steps, 0);
    }

    /** Percent-encodes one path segment so a version string cannot escape the path. */
    public static String urlSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
