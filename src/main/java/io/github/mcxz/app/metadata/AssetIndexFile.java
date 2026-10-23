package io.github.mcxz.app.metadata;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mcxz.app.domain.FileIntegrity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The asset index: {@code assets/indexes/<id>.json}.
 *
 * <p>Every entry is content addressed: the object lives at
 * {@code assets/objects/<hash[0..2]>/<hash>}, so the index only needs the hash
 * and size. That also means the same object is shared by every game version that
 * references the same file, which is why the installer must never overwrite an
 * existing object with a different one.
 *
 * @param id the index id
 * @param objects asset name to object descriptor
 * @param virtual whether the legacy game needs the objects copied into
 *     {@code assets/virtual/<id>}; only pre-1.7 versions set this
 * @param mapToResources whether legacy versions read {@code assets/<id>} directly
 */
public record AssetIndexFile(
        String id,
        Map<String, AssetObject> objects,
        boolean virtual,
        boolean mapToResources) {

    public AssetIndexFile {
        java.util.Objects.requireNonNull(id, "id");
        objects = objects == null ? Map.of() : Map.copyOf(objects);
    }

    /**
     * One content-addressed asset.
     *
     * @param hash the SHA-1, which is also the on-disk name
     * @param size the exact size in bytes
     */
    public record AssetObject(String hash, long size) {
        public AssetObject {
            java.util.Objects.requireNonNull(hash, "hash");
            if (hash.isBlank()) {
                throw new IllegalArgumentException("asset hash must not be blank");
            }
        }

        /** The path under {@code assets/objects/}, e.g. {@code ab/abcdef...}. */
        public String objectsPath() {
            return hash.substring(0, 2) + "/" + hash;
        }

        /** The path under the assets CDN, which mirrors {@link #objectsPath()}. */
        public String resourcePath() {
            return objectsPath();
        }

        public FileIntegrity integrity() {
            return FileIntegrity.ofSha1(size, hash);
        }
    }

    public boolean isEmpty() {
        return objects.isEmpty();
    }

    /**
     * Returns whether a legacy game needs the objects copied out of
     * {@code assets/objects}.
     *
     * @return {@code true} when {@code virtual} or {@code map_to_resources} is set
     */
    public boolean needsMaterialisation() {
        return virtual || mapToResources;
    }

    /**
     * Builds the name-to-hash links a legacy install needs.
     *
     * <p>Only meaningful when {@link #needsMaterialisation()} is true: modern
     * versions address objects by hash directly and must not get a duplicated
     * tree. The list follows the index order, which is sorted by name because
     * the map is a {@link TreeMap} — that keeps the resulting plan stable and
     * therefore testable.
     *
     * @return one link per object, in name order
     */
    public List<io.github.mcxz.app.domain.InstallPlan.AssetLink> assetLinks() {
        List<io.github.mcxz.app.domain.InstallPlan.AssetLink> links = new ArrayList<>(objects.size());
        for (Map.Entry<String, AssetObject> entry : objects.entrySet()) {
            links.add(new io.github.mcxz.app.domain.InstallPlan.AssetLink(
                    entry.getKey(), entry.getValue().hash()));
        }
        return links;
    }

    public int size() {
        return objects.size();
    }

    public long totalBytes() {
        long total = 0;
        for (AssetObject object : objects.values()) {
            total += Math.max(0, object.size());
        }
        return total;
    }

    /**
     * Parses an asset index document.
     *
     * <p>An index with zero objects is accepted: some very old versions ship an
     * empty index and the game copes.
     */
    public static AssetIndexFile parse(String json, String fallbackId)
            throws MetadataMapper.MetadataException {
        JsonNode root = MetadataMapper.readTree(json, "asset index");
        if (!root.isObject()) {
            throw new MetadataMapper.MetadataException(
                    MetadataMapper.invalid("asset index", "err.assetindex.rootNotObject"));
        }
        String id = MetadataMapper.optionalText(root, "id", fallbackId);
        if (id.isBlank()) {
            id = fallbackId;
        }
        if (id.isBlank()) {
            throw new MetadataMapper.MetadataException(
                    MetadataMapper.invalid("asset index", "err.assetindex.missingId"));
        }
        boolean virtual = MetadataMapper.optionalBoolean(root, "virtual", false);
        boolean mapToResources = MetadataMapper.optionalBoolean(root, "map_to_resources", false);

        JsonNode objectsNode = root.get("objects");
        Map<String, AssetObject> objects = new TreeMap<>();
        if (objectsNode != null && objectsNode.isObject()) {
            var fields = objectsNode.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                JsonNode value = entry.getValue();
                if (!value.isObject()) {
                    throw new MetadataMapper.MetadataException(
                            MetadataMapper.invalid("asset index",
                                    "err.assetindex.elementNotObject", "objects." + entry.getKey()));
                }
                String hash = MetadataMapper.normalizeHex(
                        MetadataMapper.requiredText(value, "hash", "asset index"));
                long size = MetadataMapper.optionalLong(value, "size", -1L);
                objects.put(entry.getKey(), new AssetObject(hash, size));
            }
        }
        return new AssetIndexFile(id, objects, virtual, mapToResources);
    }

    /** All object descriptors, without the asset names. */
    public List<AssetObject> distinctObjects() {
        List<AssetObject> result = new ArrayList<>(objects.size());
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (AssetObject object : objects.values()) {
            if (seen.add(object.hash())) {
                result.add(object);
            }
        }
        return List.copyOf(result);
    }
}
