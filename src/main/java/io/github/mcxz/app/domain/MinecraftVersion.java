package io.github.mcxz.app.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * One entry from the official version manifest.
 *
 * @param id the version id, e.g. {@code "26.3"}; also the name of the resulting
 *     version directory under {@code versions/}
 * @param rawType the exact {@code type} string from the manifest (see
 *     {@link VersionType#fromManifest})
 * @param type the normalised type
 * @param url the URL of this version's JSON document
 * @param releaseTime when Mojang published the version
 * @param sha1 the SHA-1 of the version JSON document, as published by the
 *     manifest; may be blank for very old entries
 */
public record MinecraftVersion(
        String id,
        String rawType,
        VersionType type,
        String url,
        Instant releaseTime,
        String sha1) {

    public MinecraftVersion {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(releaseTime, "releaseTime");
        rawType = rawType == null ? type.id() : rawType;
        sha1 = sha1 == null ? "" : sha1;
    }

    public boolean isStable() {
        return type.isStable();
    }
}
