package io.github.mcxz.app.loader;

import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.metadata.MavenCoordinates;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Helpers shared by the loader implementations.
 *
 * <p>Kept here rather than duplicated in each loader because the layout of a
 * library inside the game directory is one of the few things every mod loader
 * agrees on, and getting it wrong silently produces a 404 on every library.
 *
 * <p>Coordinate <em>parsing</em> lives in {@link MavenCoordinates} because Mojang
 * metadata uses the same syntax; this class only adds the loader-specific notion
 * of "this coordinate as a file under {@code libraries/}".
 */
public final class LoaderSupport {

    private LoaderSupport() {
    }

    /**
     * Builds a library file entry from a coordinate and a Maven base URL.
     *
     * @param coordinate the library coordinate
     * @param mavenBase the repository root, e.g. {@code https://maven.fabricmc.net/}
     * @param integrity known integrity, or {@link FileIntegrity#UNKNOWN}
     */
    public static ManagedFile libraryFile(
            MavenCoordinates.Coordinate coordinate, String mavenBase, FileIntegrity integrity) {
        String path = "libraries/" + coordinate.mavenPath();
        URI url = null;
        if (mavenBase != null && !mavenBase.isBlank()) {
            url = URI.create(MavenCoordinates.artifactUrl(mavenBase, coordinate));
        }
        return new ManagedFile(path, integrity, url, false);
    }

    /**
     * A library file whose hashes are not published anywhere.
     *
     * <p>Fabric and Quilt profiles list libraries by coordinate and repository
     * only. Many of those repositories (including the mirrors) do not publish
     * {@code .sha1} sidecars, so the installer cannot verify them. The file is
     * still marked unverifiable rather than silently treated as checked.
     */
    public static ManagedFile unverifiedLibrary(
            MavenCoordinates.Coordinate coordinate, String mavenBase) {
        return libraryFile(coordinate, mavenBase, FileIntegrity.UNKNOWN);
    }

    /**
     * The URL a Maven repository serves the SHA-1 sidecar at.
     *
     * <p>Used when vendor metadata omits hashes. A repository that hosts an
     * artifact usually publishes its digest next to it, and fetching it is far
     * cheaper than downloading a jar twice.
     */
    public static URI sidecarSha1Url(URI artifactUrl) {
        return URI.create(artifactUrl.toString() + ".sha1");
    }

    /**
     * Extracts the first 40 hex characters from a {@code .sha1} sidecar body.
     *
     * <p>Some repositories return the bare digest, others return it with a file
     * name or trailing whitespace; anything that does not contain a digest is
     * rejected so the caller keeps its "unknown" state instead of trusting junk.
     * A 404 page rendered as HTML therefore yields {@code ""}, not a fake hash.
     */
    public static String parseSidecarSha1(String body) {
        if (body == null) {
            return "";
        }
        String trimmed = body.trim();
        if (trimmed.length() >= 40) {
            String candidate = trimmed.substring(0, 40).toLowerCase(java.util.Locale.ROOT);
            if (candidate.matches("[0-9a-f]{40}")) {
                return candidate;
            }
        }
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("[0-9a-fA-F]{40}").matcher(trimmed);
        if (matcher.find()) {
            return matcher.group().toLowerCase(java.util.Locale.ROOT);
        }
        return "";
    }

    /**
     * The version id a loader installs under, given the loader's own convention.
     *
     * @param template a template such as {@code "fabric-loader-%1$s-%2$s"}
     * @param loaderVersion the loader version
     * @param minecraftVersion the game version
     */
    public static String versionId(String template, String loaderVersion, String minecraftVersion) {
        return String.format(java.util.Locale.ROOT, template, loaderVersion, minecraftVersion);
    }

    /** De-duplicated list of strings, preserving the first-occurrence order. */
    public static List<String> distinct(List<String> values) {
        List<String> result = new ArrayList<>(values.size());
        Set<String> seen = new HashSet<>();
        for (String value : values) {
            if (seen.add(value)) {
                result.add(value);
            }
        }
        return result;
    }

    /**
     * Rewrites the top-level {@code id} of a launcher profile so it matches the
     * version directory the profile is written to.
     *
     * <p>Version profiles are looked up by the {@code id} inside the JSON, and a
     * launcher that finds the directory and the id disagreeing may either ignore
     * the profile or list it twice. Normalising here keeps "directory name equals
     * JSON id" true for every loader, instead of relying on each vendor to have
     * chosen the id the installer picked.
     *
     * @param profileJson the profile document as returned by the loader's service
     * @param versionId the id to write into it
     * @throws java.io.IOException when the document is not a JSON object
     */
    public static String withNormalizedProfileId(String profileJson, String versionId)
            throws java.io.IOException {
        try {
            com.fasterxml.jackson.databind.JsonNode parsed =
                    io.github.mcxz.app.metadata.MetadataMapper.readTree(profileJson, "profile");
            if (!(parsed instanceof com.fasterxml.jackson.databind.node.ObjectNode node)) {
                throw new java.io.IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.notObjectDetail"));
            }
            node.put("id", versionId);
            return io.github.mcxz.app.metadata.MetadataMapper.mapper()
                    .writeValueAsString(node);
        } catch (io.github.mcxz.app.metadata.MetadataMapper.MetadataException
                | com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new java.io.IOException(io.github.mcxz.app.i18n.Messages.english("err.profile.normalizeFailed"), e);
        }
    }

    /**
     * De-duplicates files by target path, keeping the first entry that has
     * integrity information.
     *
     * <p>Loader profiles routinely re-list a library that the vanilla version
     * JSON already provides, sometimes without hashes. Keeping the hashed copy
     * preserves verifiability; keeping the first copy regardless would silently
     * downgrade a verified file to an unverified one.
     */
    public static List<ManagedFile> preferVerified(
            List<ManagedFile> first, List<ManagedFile> second) {
        List<ManagedFile> combined = new ArrayList<>(first.size() + second.size());
        combined.addAll(first);
        combined.addAll(second);
        List<ManagedFile> result = new ArrayList<>(combined.size());
        java.util.Map<String, Integer> indexByKey = new java.util.LinkedHashMap<>();
        for (ManagedFile file : combined) {
            String key = file.deduplicationKey();
            Integer existing = indexByKey.get(key);
            if (existing == null) {
                indexByKey.put(key, result.size());
                result.add(file);
                continue;
            }
            ManagedFile kept = result.get(existing);
            if (!kept.integrity().isVerifiable() && file.integrity().isVerifiable()) {
                result.set(existing, file);
            }
        }
        return result;
    }
}
