package io.github.mcxz.app.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mcxz.app.metadata.MavenCoordinates;
import io.github.mcxz.app.metadata.MetadataMapper;
import java.io.IOException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Merges a vanilla version JSON and a mod-loader profile JSON into one
 * standalone, self-contained {@code versions/<id>/<id>.json} without
 * {@code inheritsFrom}.
 *
 * <p>Installing a modded version as a self-contained directory (alongside
 * {@code versions/<id>/<id>.jar}) matches HMCL's layout and prevents launchers
 * from listing a duplicate standalone vanilla entry under {@code versions/<mc>/}.
 */
final class VersionJsonMerger {

    private VersionJsonMerger() {
    }

    /**
     * Produces a vanilla version JSON renamed to a custom {@code versionId}
     * while preserving {@code clientVersion} so launchers recognize the base MC version.
     */
    static String renameVanilla(String vanillaRawJson, String versionId, String vanillaVersion) {
        ObjectMapper mapper = MetadataMapper.mapper();
        ObjectNode renamed = readObject(mapper, vanillaRawJson);
        renamed.put("id", versionId);
        renamed.put("clientVersion", vanillaVersion);
        try {
            return mapper.writeValueAsString(renamed);
        } catch (IOException e) {
            throw new IllegalStateException("failed to serialize renamed vanilla version json", e);
        }
    }

    static String merge(
            String vanillaRawJson,
            String loaderRawJson,
            String versionId,
            String vanillaVersion) {
        ObjectMapper mapper = MetadataMapper.mapper();
        ObjectNode vanilla = readObject(mapper, vanillaRawJson);
        ObjectNode loader = readObject(mapper, loaderRawJson);

        ObjectNode merged = vanilla.deepCopy();
        merged.put("id", versionId);
        merged.put("clientVersion", vanillaVersion);
        merged.remove("inheritsFrom");
        merged.remove("jar");

        copyNonBlankText(loader, merged, "mainClass");
        copyNonBlankText(loader, merged, "type");
        copyNonBlankText(loader, merged, "time");
        copyNonBlankText(loader, merged, "releaseTime");
        copyNonBlankText(loader, merged, "minecraftArguments");

        JsonNode loaderLogging = loader.get("logging");
        if (loaderLogging instanceof ObjectNode obj && !obj.isEmpty()) {
            merged.set("logging", obj.deepCopy());
        }

        mergeArguments(mapper, vanilla.get("arguments"), loader.get("arguments"), merged);
        mergeLibraries(mapper, vanilla.get("libraries"), loader.get("libraries"), merged);

        Iterator<Map.Entry<String, JsonNode>> extra = loader.fields();
        while (extra.hasNext()) {
            Map.Entry<String, JsonNode> entry = extra.next();
            String key = entry.getKey();
            if ("id".equals(key)
                    || "inheritsFrom".equals(key)
                    || "jar".equals(key)
                    || "mainClass".equals(key)
                    || "type".equals(key)
                    || "time".equals(key)
                    || "releaseTime".equals(key)
                    || "minecraftArguments".equals(key)
                    || "logging".equals(key)
                    || "arguments".equals(key)
                    || "libraries".equals(key)) {
                continue;
            }
            merged.set(key, entry.getValue().deepCopy());
        }

        try {
            return mapper.writeValueAsString(merged);
        } catch (IOException e) {
            throw new IllegalStateException("failed to serialize merged version json", e);
        }
    }

    private static ObjectNode readObject(ObjectMapper mapper, String raw) {
        if (raw == null || raw.isBlank()) {
            return mapper.createObjectNode();
        }
        try {
            JsonNode tree = mapper.readTree(raw);
            return tree instanceof ObjectNode obj ? obj : mapper.createObjectNode();
        } catch (IOException e) {
            return mapper.createObjectNode();
        }
    }

    private static void copyNonBlankText(ObjectNode from, ObjectNode to, String field) {
        JsonNode node = from.get(field);
        if (node != null && node.isTextual() && !node.asText().isBlank()) {
            to.put(field, node.asText());
        }
    }

    private static void mergeArguments(
            ObjectMapper mapper,
            JsonNode vanillaArgs,
            JsonNode loaderArgs,
            ObjectNode merged) {
        if (!(vanillaArgs instanceof ObjectNode) && !(loaderArgs instanceof ObjectNode)) {
            return;
        }
        ObjectNode result = mapper.createObjectNode();
        if (vanillaArgs instanceof ObjectNode vObj) {
            vObj.fields().forEachRemaining(e -> {
                if (e.getValue() instanceof ArrayNode arr) {
                    result.set(e.getKey(), arr.deepCopy());
                } else {
                    result.set(e.getKey(), e.getValue().deepCopy());
                }
            });
        }
        if (loaderArgs instanceof ObjectNode lObj) {
            lObj.fields().forEachRemaining(e -> {
                String key = e.getKey();
                JsonNode val = e.getValue();
                if (val instanceof ArrayNode lArr) {
                    ArrayNode combined = result.get(key) instanceof ArrayNode existing
                            ? existing
                            : mapper.createArrayNode();
                    for (JsonNode item : lArr) {
                        combined.add(item.deepCopy());
                    }
                    result.set(key, combined);
                } else {
                    result.set(key, val.deepCopy());
                }
            });
        }
        merged.set("arguments", result);
    }

    private static void mergeLibraries(
            ObjectMapper mapper,
            JsonNode vanillaLibs,
            JsonNode loaderLibs,
            ObjectNode merged) {
        ArrayNode combined = mapper.createArrayNode();
        Set<String> loaderKeys = new HashSet<>();
        if (loaderLibs instanceof ArrayNode lArr) {
            for (JsonNode lib : lArr) {
                combined.add(lib.deepCopy());
                libraryIdentityKey(lib).ifPresent(loaderKeys::add);
            }
        }
        if (vanillaLibs instanceof ArrayNode vArr) {
            for (JsonNode lib : vArr) {
                Optional<String> key = libraryIdentityKey(lib);
                if (key.isPresent() && loaderKeys.contains(key.get())) {
                    continue;
                }
                combined.add(lib.deepCopy());
            }
        }
        if (!combined.isEmpty() || vanillaLibs != null || loaderLibs != null) {
            merged.set("libraries", combined);
        }
    }

    private static Optional<String> libraryIdentityKey(JsonNode lib) {
        if (!(lib instanceof ObjectNode obj)) {
            return Optional.empty();
        }
        JsonNode nameNode = obj.get("name");
        if (nameNode == null || !nameNode.isTextual() || nameNode.asText().isBlank()) {
            return Optional.empty();
        }
        String artifactKey;
        try {
            MavenCoordinates.Coordinate coord = MavenCoordinates.parse(nameNode.asText());
            artifactKey = coord.groupId() + ":" + coord.artifactId()
                    + (coord.classifier().isEmpty() ? "" : ":" + coord.classifier())
                    + ":" + coord.extension();
        } catch (IllegalArgumentException e) {
            artifactKey = nameNode.asText();
        }
        JsonNode rules = obj.get("rules");
        String rulesKey = (rules == null || rules.isEmpty()) ? "" : "|" + rules.toString();
        return Optional.of(artifactKey + rulesKey);
    }
}
