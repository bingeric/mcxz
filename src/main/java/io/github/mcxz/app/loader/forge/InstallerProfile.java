package io.github.mcxz.app.loader.forge;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.metadata.MavenCoordinates;
import io.github.mcxz.app.metadata.MetadataMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The {@code install_profile.json} plus {@code version.json} that ship inside a
 * Forge or NeoForge installer jar.
 *
 * <h2>Why the installer jar is the metadata source</h2>
 *
 * <p>Forge and NeoForge publish no separate metadata document: the launch profile
 * ({@code version.json}) and the installation recipe ({@code install_profile.json})
 * exist only as entries inside the installer jar. Everything an offline install
 * needs is in there, so reading it once is the whole of "version discovery" for a
 * chosen build.
 *
 * <h2>Two different JSON dialects in one class</h2>
 *
 * <p>{@code version.json} uses Mojang's library shape
 * ({@code downloads.artifact.{path,url,sha1,size}}), while
 * {@code install_profile.json} uses the older flat shape ({@code {"name": ...}})
 * where the download path has to be derived from the Maven coordinates. Both are
 * parsed here because a caller always needs both at the same time.
 *
 * <h2>{@code data} values have three syntaxes</h2>
 *
 * <p>A processor placeholder such as {@code {MC_SLIM}} is bound to a string in
 * {@code data}. That string is one of:
 *
 * <ul>
 *   <li>{@code [group:artifact:version[:classifier][@ext]]} — a Maven artifact that
 *       must be downloaded and passed by path (e.g. {@code [net.minecraft:client:1.20.1-20230612.114412:slim]})
 *   <li>{@code 'deadbeef...'} — a bare literal, in practice a SHA-1
 *       ({@code data.MC_SLIM_SHA})
 *   <li>{@code /data/client.lzma} — an entry inside the installer jar itself
 *   </li>
 * </ul>
 *
 * <p>Treating these three the same way is how an installer ends up passing a
 * checksum where a file path belongs, so they are modelled as distinct variants.
 *
 * @param spec profile format version; {@code 0} is the pre-1.13 dialect, {@code 1} the modern one
 * @param minecraftVersion the Minecraft version this build installs on top of
 * @param versionId the id written under {@code versions/}, e.g. {@code 1.20.1-forge-47.4.0}
 * @param profileName the launcher profile key, {@code "forge"} or {@code "NeoForge"}
 * @param path optional artifact coordinates of the patched game jar (older spec, can be empty)
 * @param versionJson the raw {@code version.json} text, so callers do not re-read the jar
 * @param libraries every library the installation recipe needs
 * @param processors the post-processing programs, unfiltered by side
 * @param data placeholder bindings, keyed by placeholder name then by side
 */
public record InstallerProfile(
        int spec,
        String minecraftVersion,
        String versionId,
        String profileName,
        String path,
        String versionJson,
        List<Library> libraries,
        List<Processor> processors,
        Map<String, Map<String, String>> data) {

    public InstallerProfile {
        libraries = List.copyOf(libraries);
        processors = List.copyOf(processors);
        data = immutableDeepCopy(data);
        versionJson = versionJson == null ? "" : versionJson;
        path = path == null ? "" : path;
    }

    private static Map<String, Map<String, String>> immutableDeepCopy(
            Map<String, Map<String, String>> source) {
        Map<String, Map<String, String>> copy = new LinkedHashMap<>();
        if (source != null) {
            source.forEach((key, sides) -> copy.put(key, Map.copyOf(sides)));
        }
        return Map.copyOf(copy);
    }

    /** One entry of {@code install_profile.json}'s {@code libraries} array. */
    public record Library(MavenCoordinates.Coordinate coordinate) {
    }

    /**
     * One entry of {@code processors}: a jar to run plus the arguments for it.
     *
     * <p>{@code sides} is empty for processors that run on both sides. That is not
     * the same as "unknown": the installer itself treats an absent list as
     * "everywhere", so an empty list must keep its meaning rather than be
     * normalised into {@code server}.
     *
     * @param sides explicit side restriction, empty when the processor runs on both
     * @param jar Maven coordinates of the processor's main jar, or {@code null} when unparseable
     * @param classpath additional dependency coordinates
     * @param arguments raw argument templates, still containing {@code {PLACEHOLDER}}s
     * @param outputs raw {@code outputs} expression, empty when the profile publishes none
     */
    public record Processor(
            List<String> sides,
            String jar,
            List<String> classpath,
            List<String> arguments,
            String outputs) {

        public Processor {
            sides = sides == null ? List.of() : List.copyOf(sides);
            classpath = classpath == null ? List.of() : List.copyOf(classpath);
            arguments = arguments == null ? List.of() : List.copyOf(arguments);
            outputs = outputs == null ? "" : outputs;
        }

        /** Whether this processor runs for the client side. */
        public boolean runsOnClient() {
            return sides.isEmpty() || sides.contains("client");
        }

        /** Whether the profile publishes output files for this processor. */
        public boolean hasOutputs() {
            return !outputs.isBlank();
        }

        public java.util.Optional<MavenCoordinates.Coordinate> jarCoordinate() {
            return parseOptional(jar);
        }
    }

    /**
     * Parses an {@code install_profile.json} document.
     *
     * @param json the document text
     * @param versionJson the sibling {@code version.json} text to attach
     * @throws MetadataMapper.MetadataException when the document is not a usable
     *     Forge installation profile
     */
    public static InstallerProfile parse(String json, String versionJson)
            throws MetadataMapper.MetadataException {
        JsonNode root = MetadataMapper.readTree(json, "Forge/NeoForge install_profile.json");
        if (!root.isObject()) {
            throw new MetadataMapper.MetadataException(
                    MetadataMapper.invalid("install_profile.json", "期望一个 JSON 对象"));
        }
        List<Library> libraries = parseLibraries(root.get("libraries"));
        List<Processor> processors = parseProcessors(root.get("processors"));
        Map<String, Map<String, String>> data = parseData(root.get("data"));
        return new InstallerProfile(
                (int) MetadataMapper.optionalLong(root, "spec", 1L),
                MetadataMapper.requiredText(root, "minecraft", "install_profile.json"),
                MetadataMapper.requiredText(root, "version", "install_profile.json"),
                MetadataMapper.optionalText(root, "profile", ""),
                MetadataMapper.optionalText(root, "path", ""),
                versionJson,
                libraries,
                processors,
                data);
    }

    private static List<Library> parseLibraries(JsonNode node)
            throws MetadataMapper.MetadataException {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new MetadataMapper.MetadataException(
                    MetadataMapper.invalid("install_profile.json", "libraries 不是数组"));
        }
        List<Library> libraries = new ArrayList<>();
        for (JsonNode entry : node) {
            // The flat shape carries only "name"; a "downloads" block is tolerated
            // because a few third-party profiles add one.
            String name = MetadataMapper.optionalText(entry, "name", "");
            if (name.isBlank()) {
                continue;
            }
            java.util.Optional<MavenCoordinates.Coordinate> coordinate =
                    parseOptional(name);
            if (coordinate.isPresent()) {
                libraries.add(new Library(coordinate.get()));
            }
            // An unparseable coordinate is skipped here and reported by the caller,
            // which can tell the user which library was dropped.
        }
        return libraries;
    }

    private static List<Processor> parseProcessors(JsonNode node)
            throws MetadataMapper.MetadataException {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new MetadataMapper.MetadataException(
                    MetadataMapper.invalid("install_profile.json", "processors 不是数组"));
        }
        List<Processor> processors = new ArrayList<>();
        for (JsonNode entry : node) {
            processors.add(new Processor(
                    readStrings(entry.get("sides")),
                    MetadataMapper.optionalText(entry, "jar", ""),
                    readStrings(entry.get("classpath")),
                    readStrings(entry.get("args")),
                    MetadataMapper.optionalText(entry, "outputs", "")));
        }
        return processors;
    }

    private static Map<String, Map<String, String>> parseData(JsonNode node)
            throws MetadataMapper.MetadataException {
        if (node == null || node.isNull()) {
            return Map.of();
        }
        if (!node.isObject()) {
            throw new MetadataMapper.MetadataException(
                    MetadataMapper.invalid("install_profile.json", "data 不是对象"));
        }
        Map<String, Map<String, String>> data = new LinkedHashMap<>();
        node.fields().forEachRemaining(entry -> {
            JsonNode value = entry.getValue();
            Map<String, String> sides = new LinkedHashMap<>();
            if (value.isObject()) {
                // Modern shape: {"client": "...", "server": "..."}.
                value.fields().forEachRemaining(side -> {
                    if (side.getValue().isTextual()) {
                        sides.put(side.getKey(), side.getValue().asText());
                    }
                });
            } else if (value.isArray()) {
                // Older shape: a two-element array, client first.
                if (value.size() > 0 && value.get(0).isTextual()) {
                    sides.put("client", value.get(0).asText());
                }
                if (value.size() > 1 && value.get(1).isTextual()) {
                    sides.put("server", value.get(1).asText());
                }
            } else if (value.isTextual()) {
                sides.put("client", value.asText());
                sides.put("server", value.asText());
            }
            if (!sides.isEmpty()) {
                data.put(entry.getKey(), sides);
            }
        });
        return data;
    }

    private static List<String> readStrings(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>(node.size());
        for (JsonNode element : node) {
            if (element.isTextual()) {
                values.add(element.asText());
            }
        }
        return values;
    }

    private static java.util.Optional<MavenCoordinates.Coordinate> parseOptional(String name) {
        if (name == null || name.isBlank()) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(MavenCoordinates.parse(name.trim()));
        } catch (RuntimeException e) {
            return java.util.Optional.empty();
        }
    }

    /**
     * Resolves a {@code data} binding for one side.
     *
     * @param key placeholder name, e.g. {@code MC_SLIM}
     * @param side {@code client} or {@code server}
     * @return the bound value, or empty when the profile does not define it for
     *     that side
     */
    public java.util.Optional<DataValue> binding(String key, String side) {
        Map<String, String> sides = data.get(key);
        if (sides == null) {
            return java.util.Optional.empty();
        }
        String raw = sides.get(side);
        if (raw == null) {
            // A single-valued binding applies to both sides.
            raw = sides.get("client");
        }
        if (raw == null) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(DataValue.parse(raw));
    }

    /**
     * The client-side processors, in profile order.
     *
     * <p>For Forge 1.20.1 this is six of the ten entries (the four
     * {@code ["server"]} steps are dropped). The count is asserted in the tests
     * because a silent change in side handling would run the server half of the
     * pipeline against a client jar.
     */
    public List<Processor> clientProcessors() {
        List<Processor> clients = new ArrayList<>();
        for (Processor processor : processors) {
            if (processor.runsOnClient()) {
                clients.add(processor);
            }
        }
        return List.copyOf(clients);
    }

    /** Every library of this profile as {@code group:artifact:version[:classifier]}. */
    public List<String> libraryNames() {
        List<String> names = new ArrayList<>(libraries.size());
        for (Library library : libraries) {
            names.add(library.coordinate().mavenPath());
        }
        return List.copyOf(names);
    }

    /**
     * A {@code data} binding value, resolved according to its syntax.
     *
     * <p>Sealed because the three shapes are used for genuinely different things:
     * one becomes a {@code ManagedFile}, one becomes a checksum, one becomes an
     * extraction from the installer jar. Collapsing them loses that distinction.
     */
    public sealed interface DataValue
            permits DataValue.MavenArtifact, DataValue.Literal, DataValue.ArchiveEntry {

        /** Parses one {@code data} value. */
        static DataValue parse(String raw) {
            String value = raw == null ? "" : raw.trim();
            if (value.length() >= 2 && value.startsWith("[") && value.endsWith("]")) {
                String inner = value.substring(1, value.length() - 1).trim();
                java.util.Optional<MavenCoordinates.Coordinate> coordinate = parseOptional(inner);
                if (coordinate.isPresent()) {
                    return new MavenArtifact(coordinate.get());
                }
                return new Literal(inner);
            }
            if (value.length() >= 2 && value.startsWith("'") && value.endsWith("'")) {
                return new Literal(value.substring(1, value.length() - 1));
            }
            if (value.startsWith("/")) {
                return new ArchiveEntry(value);
            }
            return new Literal(value);
        }

        /** A Maven artifact the profile references but does not list in {@code libraries}. */
        record MavenArtifact(MavenCoordinates.Coordinate coordinate) implements DataValue {
        }

        /** A free-form string: a checksum, a side name, a version. */
        record Literal(String value) implements DataValue {
        }

        /** A path inside the installer jar, always {@code /}-prefixed. */
        record ArchiveEntry(String entry) implements DataValue {
        }
    }

    /**
     * Convenience for tests and logs: the {@code arguments} of a processor rendered
     * with placeholders intact.
     */
    public static String describeArguments(Processor processor) {
        return String.join(" ", processor.arguments());
    }

    /**
     * Renders a coordinate for diagnostics without throwing on a bad profile.
     */
    static String describe(InstallPlan.ProcArg argument) {
        if (argument instanceof InstallPlan.ProcArg.Literal literal) {
            return literal.value();
        }
        if (argument instanceof InstallPlan.ProcArg.GameFile file) {
            return file.relativePath();
        }
        return "client.lzma";
    }

    /** Lower-case side id used throughout the profile format. */
    static String side() {
        return "client";
    }

    /** Normalises a side id so {@code CLIENT} and {@code client} compare equal. */
    static String normalizeSide(String side) {
        return side == null ? "" : side.trim().toLowerCase(Locale.ROOT);
    }
}
