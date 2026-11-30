package io.github.mcxz.app.domain;

import java.net.URI;
import java.util.Objects;

/**
 * A place files can be fetched from.
 *
 * <p>Sources are finite and enumerable, and each one advertises which
 * {@link ResourceKind}s it is allowed to serve. The resolver picks a source per
 * request; the download layer only ever sees a ready-made URL, so a source can
 * never be consulted from inside a download worker.
 *
 * @param id short stable id, e.g. {@code "mojang"} or {@code "bmclapi"}
 * @param displayName name shown in the UI and logs
 * @param baseUri the source's root URI
 * @param supported the kinds of resource this source may serve
 * @param priority lower value wins when several sources can serve a request
 * @param mirror {@code true} for a mirror/re-proxy, {@code false} for the
 *     canonical upstream host of whatever that source serves
 */
public record DownloadSource(
        String id,
        String displayName,
        URI baseUri,
        java.util.Set<ResourceKind> supported,
        int priority,
        boolean mirror) {

    public DownloadSource {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(baseUri, "baseUri");
        Objects.requireNonNull(supported, "supported");
        if (id.isBlank()) {
            throw new IllegalArgumentException("id must not be blank");
        }
        if (!"https".equalsIgnoreCase(baseUri.getScheme())) {
            // Plain HTTP would let anyone on the path swap game binaries.
            throw new IllegalArgumentException(
                    "Download sources must use https, got: " + baseUri);
        }
        supported = java.util.Set.copyOf(supported);
    }

    public boolean serves(ResourceKind kind) {
        return supported.contains(kind);
    }

    /**
     * Whether this source is the canonical upstream rather than a mirror.
     *
     * <p>This is an explicit property, not something inferred from the id: the
     * official sources are different hosts ({@code piston-meta.mojang.com},
     * {@code resources.download.minecraft.net}, {@code meta.fabricmc.net},
     * {@code meta.quiltmc.org}, {@code maven.minecraftforge.net},
     * {@code maven.neoforged.net}) and every one of them counts as official.
     * Treating only {@code "mojang"} as official would make "official sources
     * only" mode drop the asset CDN and every loader host entirely.
     */
    public boolean isOfficial() {
        return !mirror;
    }

    /**
     * Display name resolved in the current UI locale when {@link #id()} is a
     * built-in source, falling back to {@link #displayName()} for custom sources.
     */
    public String localizedName() {
        String key = switch (id) {
            case "mojang" -> "source.mojang";
            case "mojang-resources" -> "source.mojangResources";
            case "bmclapi" -> "source.bmclapi";
            case "fabric-official" -> "source.fabricOfficial";
            case "quilt-official" -> "source.quiltOfficial";
            case "fabric-maven" -> "source.fabricMaven";
            case "quilt-maven" -> "source.quiltMaven";
            case "forge-official" -> "source.forgeOfficial";
            case "neoforge-official" -> "source.neoforgeOfficial";
            case "creeperhost" -> "source.creeperhost";
            default -> null;
        };
        return key == null ? displayName : io.github.mcxz.app.i18n.Messages.get(key);
    }
}
