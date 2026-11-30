package io.github.mcxz.app.metadata;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mcxz.app.domain.FileIntegrity;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A library entry from a version JSON.
 *
 * @param name the Maven coordinate, e.g. {@code com.mojang:brigadier:1.3.10}
 * @param downloads the artifacts for this library
 * @param rules when empty, the library always applies
 * @param natives classifier mapping for native jars in the legacy format
 */
public record Library(
        String name,
        Downloads downloads,
        List<Rule> rules,
        java.util.Map<String, String> natives) {

    public Library {
        Objects.requireNonNull(name, "name");
        rules = rules == null ? List.of() : List.copyOf(rules);
        natives = natives == null ? java.util.Map.of() : java.util.Map.copyOf(natives);
    }

    /**
     * The artifacts of one library.
     *
     * @param artifact the main jar, or empty when this library only has natives
     * @param classifiers native jars by classifier
     */
    public record Downloads(Artifact artifact, java.util.Map<String, Artifact> classifiers) {
        public Downloads {
            classifiers = classifiers == null ? java.util.Map.of() : java.util.Map.copyOf(classifiers);
        }

        public static Downloads none() {
            return new Downloads(null, java.util.Map.of());
        }
    }

    /**
     * One downloadable artifact.
     *
     * @param path the path under the libraries directory and under a Maven root
     * @param url where to fetch it, or empty when the library has no URL (Mojang-only
     *     artifacts sometimes omit it and must be assembled from a Maven root)
     * @param integrity size and hashes, possibly unknown
     */
    public record Artifact(String path, String url, FileIntegrity integrity) {
        public Artifact {
            Objects.requireNonNull(path, "path");
            url = url == null ? "" : url;
            integrity = integrity == null ? FileIntegrity.UNKNOWN : integrity;
        }

        public boolean hasUrl() {
            return !url.isBlank();
        }

        public java.util.Optional<URI> uri() {
            if (!hasUrl()) {
                return java.util.Optional.empty();
            }
            try {
                return java.util.Optional.of(URI.create(url));
            } catch (IllegalArgumentException e) {
                return java.util.Optional.empty();
            }
        }
    }

    /**
     * Parses one library entry.
     *
     * @param node the JSON object
     */
    public static Library parse(JsonNode node) throws MetadataMapper.MetadataException {
        if (!node.isObject()) {
            throw new MetadataMapper.MetadataException(MetadataMapper.invalid("libraries[]", "err.library.elementNotObject"));
        }
        String name = MetadataMapper.requiredText(node, "name", "libraries[]");
        Downloads downloads = parseDownloads(node);
        List<Rule> rules = parseRules(node.get("rules"), "libraries[].rules");
        java.util.Map<String, String> natives = parseNatives(node.get("natives"));
        return new Library(name, downloads, rules, natives);
    }

    private static Downloads parseDownloads(JsonNode node) throws MetadataMapper.MetadataException {
        JsonNode downloadsNode = node.get("downloads");
        if (downloadsNode == null || !downloadsNode.isObject()) {
            String topLevelUrl = MetadataMapper.optionalText(node, "url", "");
            if (!topLevelUrl.isBlank()) {
                String name = MetadataMapper.optionalText(node, "name", "");
                try {
                    MavenCoordinates.Coordinate coord = MavenCoordinates.parse(name);
                    String artifactUrl = MavenCoordinates.artifactUrl(topLevelUrl, coord);
                    return new Downloads(
                            new Artifact(coord.mavenPath(), artifactUrl, FileIntegrity.UNKNOWN),
                            java.util.Map.of());
                } catch (IllegalArgumentException ignored) {
                    return Downloads.none();
                }
            }
            return Downloads.none();
        }
        Artifact artifact = null;
        JsonNode artifactNode = downloadsNode.get("artifact");
        if (artifactNode != null && artifactNode.isObject()) {
            artifact = parseArtifact(artifactNode, "libraries[].downloads.artifact");
        }
        java.util.Map<String, Artifact> classifiers = new java.util.LinkedHashMap<>();
        JsonNode classifiersNode = downloadsNode.get("classifiers");
        if (classifiersNode != null && classifiersNode.isObject()) {
            var it = classifiersNode.fields();
            while (it.hasNext()) {
                var entry = it.next();
                if (entry.getValue().isObject()) {
                    classifiers.put(entry.getKey(),
                            parseArtifact(entry.getValue(), "libraries[].downloads.classifiers." + entry.getKey()));
                }
            }
        }
        return new Downloads(artifact, classifiers);
    }

    private static Artifact parseArtifact(JsonNode node, String what)
            throws MetadataMapper.MetadataException {
        String path = MetadataMapper.requiredText(node, "path", what);
        String url = MetadataMapper.optionalText(node, "url", "");
        long size = MetadataMapper.optionalLong(node, "size", -1L);
        String sha1 = MetadataMapper.normalizeHex(MetadataMapper.optionalText(node, "sha1", ""));
        return new Artifact(path, url, new FileIntegrity(size, sha1, ""));
    }

    static List<Rule> parseRules(JsonNode rulesNode, String what)
            throws MetadataMapper.MetadataException {
        if (rulesNode == null || rulesNode.isNull()) {
            return List.of();
        }
        if (!rulesNode.isArray()) {
            throw new MetadataMapper.MetadataException(MetadataMapper.invalid(what, "err.library.rulesNotArray"));
        }
        List<Rule> rules = new ArrayList<>(rulesNode.size());
        for (JsonNode ruleNode : rulesNode) {
            if (!ruleNode.isObject()) {
                throw new MetadataMapper.MetadataException(MetadataMapper.invalid(what, "err.library.elementNotObject"));
            }
            String action = MetadataMapper.requiredText(ruleNode, "action", what);
            Rule.OsConstraint os = null;
            JsonNode osNode = ruleNode.get("os");
            if (osNode != null && osNode.isObject()) {
                os = new Rule.OsConstraint(
                        nullableText(osNode, "name"),
                        nullableText(osNode, "arch"),
                        nullableText(osNode, "version"));
            }
            List<Rule.FeatureConstraint> features = new ArrayList<>();
            JsonNode featuresNode = ruleNode.get("features");
            if (featuresNode != null && featuresNode.isObject()) {
                var it = featuresNode.fields();
                while (it.hasNext()) {
                    var entry = it.next();
                    if (entry.getValue().isBoolean()) {
                        features.add(new Rule.FeatureConstraint(
                                entry.getKey(), entry.getValue().asBoolean()));
                    }
                }
            }
            rules.add(new Rule(action, os, features));
        }
        return rules;
    }

    private static java.util.Map<String, String> parseNatives(JsonNode node) {
        if (node == null || !node.isObject()) {
            return java.util.Map.of();
        }
        java.util.Map<String, String> map = new java.util.LinkedHashMap<>();
        var it = node.fields();
        while (it.hasNext()) {
            var entry = it.next();
            if (entry.getValue().isTextual()) {
                map.put(entry.getKey(), entry.getValue().asText());
            }
        }
        return map;
    }

    private static String nullableText(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        return node != null && node.isTextual() ? node.asText() : null;
    }

    /** Whether this library applies on the given platform. */
    public boolean applies(Rule.Platform platform, Rule.FeatureSet features) {
        // A library with no rules always applies, but as soon as a rule list is
        // present the default flips to "excluded": every rule in the real
        // metadata is an "allow" for one specific OS, so starting from true
        // would make an OS-specific native apply everywhere. Verified against
        // 1.20.1 and 26.3: rules carry only "allow" entries.
        return Rule.evaluate(rules, rules.isEmpty(), platform, features);
    }

    /** The Maven group:artifact portion, used to find sibling artifacts. */
    public String coordinate() {
        int lastColon = name.lastIndexOf(':');
        return lastColon < 0 ? name : name.substring(0, lastColon);
    }

    public String groupId() {
        int first = name.indexOf(':');
        return first < 0 ? name : name.substring(0, first);
    }

    public String artifactId() {
        String[] parts = name.split(":");
        return parts.length >= 2 ? parts[1] : name;
    }

    public String version() {
        String[] parts = name.split(":");
        return parts.length >= 3 ? parts[2] : "";
    }

    /**
     * The classifier suffix of the coordinate, if present.
     *
     * <p>Some entries carry {@code group:artifact:version:classifier}; the
     * download path already encodes the classifier, so this is only used for
     * display.
     */
    public String classifier() {
        String[] parts = name.split(":");
        return parts.length >= 4 ? parts[3] : "";
    }

    /** Picks the native classifier for a platform, following {@code natives} rules. */
    public java.util.Optional<String> nativeClassifierFor(Rule.Platform platform) {
        String osName = platform.osName();
        String template = natives.get(osName);
        if (template == null) {
            return java.util.Optional.empty();
        }
        // The value can be a literal classifier or contain ${arch} which expands to
        // 32 or 64 for the legacy natives scheme.
        String expanded = template.replace("${arch}", platform.osArch().contains("64") ? "64" : "32");
        return java.util.Optional.of(expanded.toLowerCase(Locale.ROOT));
    }
}
