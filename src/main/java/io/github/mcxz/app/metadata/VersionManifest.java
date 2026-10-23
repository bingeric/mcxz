package io.github.mcxz.app.metadata;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mcxz.app.domain.MinecraftVersion;
import io.github.mcxz.app.domain.VersionType;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The Mojang version manifest: which Minecraft versions exist and where their
 * per-version JSON lives.
 *
 * @param latestRelease the version id Mojang marks as the current release
 * @param latestSnapshot the version id Mojang marks as the current snapshot
 * @param versions every known version, newest first
 */
public record VersionManifest(
        String latestRelease, String latestSnapshot, List<MinecraftVersion> versions) {

    public VersionManifest {
        Objects.requireNonNull(latestRelease, "latestRelease");
        Objects.requireNonNull(latestSnapshot, "latestSnapshot");
        versions = List.copyOf(versions);
        if (versions.isEmpty()) {
            throw new IllegalArgumentException("manifest must contain at least one version");
        }
    }

    /**
     * Parses {@code version_manifest_v2.json}.
     *
     * <p>Both the current ({@code latest}/{@code versions}) and the legacy
     * ({@code latest} only) shapes are accepted, because launchers still pass
     * around old manifest copies.
     */
    public static VersionManifest parse(String json) throws MetadataMapper.MetadataException {
        JsonNode root = MetadataMapper.readTree(json, "version_manifest_v2.json");
        JsonNode latest = root.get("latest");
        if (latest == null || !latest.isObject()) {
            throw new MetadataMapper.MetadataException(MetadataMapper.invalid("version_manifest_v2.json", "err.manifest.missingLatest"));
        }
        String release = MetadataMapper.requiredText(latest, "release", "manifest.latest");
        String snapshot = MetadataMapper.optionalText(latest, "snapshot", release);

        JsonNode versionsNode = root.get("versions");
        if (versionsNode == null || !versionsNode.isArray() || versionsNode.isEmpty()) {
            throw new MetadataMapper.MetadataException(MetadataMapper.invalid("version_manifest_v2.json", "err.manifest.versionsMissing"));
        }
        List<MinecraftVersion> parsed = new ArrayList<>(versionsNode.size());
        for (JsonNode v : versionsNode) {
            parsed.add(parseVersion(v));
        }
        return new VersionManifest(release, snapshot, parsed);
    }

    private static MinecraftVersion parseVersion(JsonNode node)
            throws MetadataMapper.MetadataException {
        if (!node.isObject()) {
            throw new MetadataMapper.MetadataException(MetadataMapper.invalid("manifest.versions[]", "err.manifest.elementNotObject"));
        }
        String id = MetadataMapper.requiredText(node, "id", "manifest.versions[]");
        String rawType = MetadataMapper.optionalText(node, "type", "unknown");
        String url = MetadataMapper.requiredText(node, "url", "manifest.versions[]");
        String sha1 = MetadataMapper.normalizeHex(
                MetadataMapper.optionalText(node, "sha1", ""));
        String time = MetadataMapper.optionalText(node, "releaseTime", "");
        Instant releaseTime = Instant.EPOCH;
        if (!time.isBlank()) {
            try {
                releaseTime = Instant.parse(time);
            } catch (DateTimeParseException e) {
                // A malformed timestamp must not discard an otherwise usable
                // version entry; the field is informational only.
                releaseTime = Instant.EPOCH;
            }
        }
        return new MinecraftVersion(id, rawType, VersionType.fromManifest(rawType), url, releaseTime, sha1);
    }

    /** Finds a version by exact id, or empty when the manifest does not list it. */
    public java.util.Optional<MinecraftVersion> find(String versionId) {
        return versions.stream().filter(v -> v.id().equals(versionId)).findFirst();
    }

    /** Releases only, newest first, as they appear in the manifest. */
    public List<MinecraftVersion> releases() {
        return versions.stream().filter(v -> v.type() == VersionType.RELEASE).toList();
    }
}
