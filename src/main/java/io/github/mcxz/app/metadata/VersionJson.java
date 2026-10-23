package io.github.mcxz.app.metadata;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A version JSON: {@code versions/<id>/<id>.json}, whether produced by Mojang or
 * by a mod loader that inherits from one.
 *
 * <p>Only the fields the installer needs are modelled. Launcher-specific fields
 * that must survive a round trip are kept in {@link #raw()}.
 *
 * @param id the version id
 * @param inheritsFrom the parent version id, or empty for a root version
 * @param mainClass the Java main class
 * @param libraries libraries, in application order
 * @param arguments the modern argument lists, or empty for legacy versions
 * @param minecraftArguments the legacy single-string argument line, or empty
 * @param assetIndex the asset index descriptor
 * @param assets the asset index id ({@code "legacy"} for very old versions)
 * @param javaVersion the required Java major, or 8 when unspecified
 * @param type the version type string
 * @param raw the original document, for fields this record does not model
 */
public record VersionJson(
        String id,
        String inheritsFrom,
        String mainClass,
        List<Library> libraries,
        Arguments arguments,
        String minecraftArguments,
        AssetIndex assetIndex,
        String assets,
        JavaVersion javaVersion,
        String type,
        JsonNode raw) {

    public VersionJson {
        Objects.requireNonNull(id, "id");
        inheritsFrom = inheritsFrom == null ? "" : inheritsFrom;
        mainClass = mainClass == null ? "" : mainClass;
        libraries = libraries == null ? List.of() : List.copyOf(libraries);
        minecraftArguments = minecraftArguments == null ? "" : minecraftArguments;
        assets = assets == null ? "" : assets;
        type = type == null ? "" : type;
    }

    /**
     * The modern {@code arguments} object.
     *
     * @param game game arguments
     * @param jvm JVM arguments
     */
    public record Arguments(List<Argument> game, List<Argument> jvm) {
        public static final Arguments EMPTY = new Arguments(List.of(), List.of());

        public Arguments {
            game = game == null ? List.of() : List.copyOf(game);
            jvm = jvm == null ? List.of() : List.copyOf(jvm);
        }
    }

    /**
     * One argument, which may be a bare string or a conditional object.
     *
     * <p>{@code value} is a list rather than a single string because the modern
     * format allows a conditional object to carry a <em>group</em> of arguments
     * that must be passed together:
     * <pre>{@code
     * {"rules": [{"action": "allow", "features": {"has_custom_resolution": true}}],
     *  "value": ["--width", "${resolution_width}", "--height", "${resolution_height}"]}
     * }</pre>
     * Real 1.20.1 metadata contains six such groups. Modelling the value as a
     * single string would either drop them or fail the whole document.
     *
     * @param value one or more argument texts (may contain launcher placeholders)
     * @param rules when non-empty, the argument applies only if the rules match
     */
    public record Argument(List<String> value, List<Rule> rules) {
        public Argument {
            Objects.requireNonNull(value, "value");
            value = List.copyOf(value);
            if (value.isEmpty()) {
                throw new IllegalArgumentException("argument value must not be empty");
            }
            rules = rules == null ? List.of() : List.copyOf(rules);
        }

        public static Argument plain(String value) {
            return new Argument(List.of(value), List.of());
        }

        public boolean applies(Rule.Platform platform, Rule.FeatureSet features) {
            // Arguments are opt-in: with no rule list the argument applies, but a
            // rule list defaults to "excluded" so that an allow rule is the only
            // way in. Real metadata relies on this: "-XstartOnFirstThread" carries
            // an allow-for-osx rule and must not be passed on Windows.
            return Rule.evaluate(rules, rules.isEmpty(), platform, features);
        }
    }

    /**
     * The asset index descriptor.
     *
     * @param id the index id, also the file name stem under {@code assets/indexes/}
     * @param url where to download the index
     * @param sha1 the index hash
     * @param size the index size
     * @param totalSize the total size of all assets, informational
     */
    public record AssetIndex(String id, String url, String sha1, long size, long totalSize) {
        public AssetIndex {
            Objects.requireNonNull(id, "id");
            url = url == null ? "" : url;
            sha1 = sha1 == null ? "" : sha1;
        }

        public boolean hasUrl() {
            return !url.isBlank();
        }
    }

    /**
     * The Java requirement.
     *
     * @param majorVersion the required major version
     * @param component the runtime component name Mojang ships, or empty
     */
    public record JavaVersion(int majorVersion, String component) {
        public JavaVersion {
            component = component == null ? "" : component;
        }

        public static final JavaVersion DEFAULT = new JavaVersion(8, "");
    }

    public boolean isRoot() {
        return inheritsFrom.isBlank();
    }

    /** Parses a version JSON document. */
    public static VersionJson parse(String json) throws MetadataMapper.MetadataException {
        JsonNode root = MetadataMapper.readTree(json, "version json");
        if (!root.isObject()) {
            throw new MetadataMapper.MetadataException(MetadataMapper.invalid("version json", "err.versionjson.rootNotObject"));
        }
        String id = MetadataMapper.requiredText(root, "id", "version json");
        String inheritsFrom = MetadataMapper.optionalText(root, "inheritsFrom", "");
        String mainClass = MetadataMapper.optionalText(root, "mainClass", "");
        String minecraftArguments = MetadataMapper.optionalText(root, "minecraftArguments", "");
        String assets = MetadataMapper.optionalText(root, "assets", "");
        String type = MetadataMapper.optionalText(root, "type", "");

        List<Library> libraries = parseLibraries(root.get("libraries"));
        Arguments arguments = parseArguments(root.get("arguments"));
        AssetIndex assetIndex = parseAssetIndex(root.get("assetIndex"));
        JavaVersion javaVersion = parseJavaVersion(root.get("javaVersion"));

        return new VersionJson(id, inheritsFrom, mainClass, libraries, arguments,
                minecraftArguments, assetIndex, assets, javaVersion, type, root);
    }

    private static List<Library> parseLibraries(JsonNode node) throws MetadataMapper.MetadataException {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new MetadataMapper.MetadataException(MetadataMapper.invalid("version json", "err.versionjson.librariesNotArray"));
        }
        List<Library> libraries = new ArrayList<>(node.size());
        for (JsonNode libraryNode : node) {
            libraries.add(Library.parse(libraryNode));
        }
        return libraries;
    }

    private static Arguments parseArguments(JsonNode node) throws MetadataMapper.MetadataException {
        if (node == null || !node.isObject()) {
            return Arguments.EMPTY;
        }
        return new Arguments(
                parseArgumentList(node.get("game"), "arguments.game"),
                parseArgumentList(node.get("jvm"), "arguments.jvm"));
    }

    private static List<Argument> parseArgumentList(JsonNode node, String what)
            throws MetadataMapper.MetadataException {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new MetadataMapper.MetadataException(MetadataMapper.invalid(what, "err.versionjson.argumentsNotArray"));
        }
        List<Argument> arguments = new ArrayList<>(node.size());
        for (JsonNode element : node) {
            if (element.isTextual()) {
                arguments.add(Argument.plain(element.asText()));
            } else if (element.isObject()) {
                List<String> values = parseArgumentValue(element.get("value"), what);
                arguments.add(
                        new Argument(values, Library.parseRules(element.get("rules"), what + "[].rules")));
            } else {
                throw new MetadataMapper.MetadataException(MetadataMapper.invalid(what, "err.versionjson.argumentInvalid"));
            }
        }
        return arguments;
    }

    /**
     * Reads an argument's {@code value}, which is either a string or an array of
     * strings. An array is a group that must be passed together, so it is kept as
     * a list and expanded by whoever builds the command line.
     */
    private static List<String> parseArgumentValue(JsonNode node, String what)
            throws MetadataMapper.MetadataException {
        if (node == null || node.isNull()) {
            throw new MetadataMapper.MetadataException(MetadataMapper.invalid(what, "err.versionjson.missingValue"));
        }
        if (node.isTextual()) {
            return List.of(node.asText());
        }
        if (!node.isArray()) {
            throw new MetadataMapper.MetadataException(
                    MetadataMapper.invalid(what, "err.versionjson.valueInvalid"));
        }
        List<String> values = new ArrayList<>(node.size());
        for (JsonNode element : node) {
            if (!element.isTextual()) {
                throw new MetadataMapper.MetadataException(
                        MetadataMapper.invalid(what, "err.versionjson.valueNotStrings"));
            }
            values.add(element.asText());
        }
        if (values.isEmpty()) {
            throw new MetadataMapper.MetadataException(MetadataMapper.invalid(what, "err.versionjson.valueEmpty"));
        }
        return values;
    }

    private static AssetIndex parseAssetIndex(JsonNode node) throws MetadataMapper.MetadataException {
        if (node == null || !node.isObject()) {
            return null;
        }
        return new AssetIndex(
                MetadataMapper.requiredText(node, "id", "assetIndex"),
                MetadataMapper.optionalText(node, "url", ""),
                MetadataMapper.normalizeHex(MetadataMapper.optionalText(node, "sha1", "")),
                MetadataMapper.optionalLong(node, "size", -1L),
                MetadataMapper.optionalLong(node, "totalSize", -1L));
    }

    private static JavaVersion parseJavaVersion(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        long major = MetadataMapper.optionalLong(node, "majorVersion", 8L);
        String component = MetadataMapper.optionalText(node, "component", "");
        return new JavaVersion((int) major, component);
    }
}
