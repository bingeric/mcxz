package io.github.mcxz.app.metadata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Covers version JSON parsing, including the argument-group shape that real
 * 1.20.1 metadata uses and that a naive parser rejects.
 */
class VersionJsonTest {

    private static final Rule.Platform WINDOWS =
            new Rule.Platform("windows", "x86_64", "10.0");

    private static String fixture() throws IOException {
        try (InputStream in = VersionJsonTest.class.getResourceAsStream("/fixtures/version-1.20.1.json")) {
            if (in == null) {
                throw new IOException("fixture missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @DisplayName("real 1.20.1 metadata parses, including its six argument groups")
    void realMetadataParses() throws Exception {
        VersionJson json = VersionJson.parse(fixture());

        assertEquals("1.20.1", json.id());
        assertTrue(json.isRoot(), "1.20.1 is a root version");
        assertEquals(17, json.javaVersion().majorVersion());
        assertFalse(json.arguments().game().isEmpty());
        assertFalse(json.arguments().jvm().isEmpty());
    }

    @Test
    @DisplayName("a conditional argument may carry a group of values, not just one string")
    void argumentGroupParses() throws Exception {
        VersionJson json = VersionJson.parse(fixture());

        // "--width"/"--height" travel together under one has_custom_resolution
        // rule. Parsing the value as a single string would either throw or lose
        // three of the four tokens.
        VersionJson.Argument resolution = json.arguments().game().stream()
                .filter(argument -> argument.value().contains("--width"))
                .findFirst()
                .orElseThrow();

        assertEquals(List.of("--width", "${resolution_width}", "--height", "${resolution_height}"),
                resolution.value());
        assertFalse(resolution.rules().isEmpty());
    }

    @Test
    @DisplayName("a plain string argument becomes a single-element group")
    void plainArgumentIsSingleton() throws Exception {
        VersionJson json = VersionJson.parse("""
                {"id": "x", "arguments": {"game": ["--demo"], "jvm": []}}
                """);

        assertEquals(List.of("--demo"), json.arguments().game().get(0).value());
        assertTrue(json.arguments().game().get(0).rules().isEmpty());
    }

    @Test
    @DisplayName("an empty argument group is rejected rather than silently dropped")
    void emptyGroupRejected() {
        assertThrows(Exception.class, () -> VersionJson.parse("""
                {"id": "x", "arguments": {"game": [{"value": []}]}}
                """));
    }

    @Test
    @DisplayName("a non-string inside an argument group is rejected")
    void nonStringGroupElementRejected() {
        assertThrows(Exception.class, () -> VersionJson.parse("""
                {"id": "x", "arguments": {"game": [{"value": ["a", 1]}]}}
                """));
    }

    @Test
    @DisplayName("an argument without a value is rejected")
    void missingValueRejected() {
        assertThrows(Exception.class, () -> VersionJson.parse("""
                {"id": "x", "arguments": {"game": [{"rules": []}]}}
                """));
    }

    @Test
    @DisplayName("a platform-gated argument applies only where its rules allow")
    void argumentRulesGateApplication() throws Exception {
        VersionJson json = VersionJson.parse("""
                {"id": "x", "arguments": {"jvm": [
                  {"rules": [{"action": "allow", "os": {"name": "osx"}}],
                   "value": "-XstartOnFirstThread"},
                  {"rules": [{"action": "allow", "os": {"name": "windows"}}],
                   "value": "-XX:HeapDumpPath=MojangTricksIntelDriversForPerformance"},
                  "-Dfile.encoding=UTF-8"
                ]}}
                """);
        Rule.FeatureSet none = Rule.FeatureSet.none();

        List<VersionJson.Argument> jvm = json.arguments().jvm();

        assertFalse(jvm.get(0).applies(WINDOWS, none), "-XstartOnFirstThread is macOS only");
        assertTrue(jvm.get(1).applies(WINDOWS, none), "the heap-dump flag is windows only");
        assertTrue(jvm.get(2).applies(WINDOWS, none), "an unconditional argument always applies");
    }

    @Test
    @DisplayName("a feature-gated argument stays off until the feature is enabled")
    void featureGatedArgument() throws Exception {
        VersionJson json = VersionJson.parse("""
                {"id": "x", "arguments": {"game": [
                  {"rules": [{"action": "allow", "features": {"has_custom_resolution": true}}],
                   "value": ["--width", "${resolution_width}"]}
                ]}}
                """);
        VersionJson.Argument argument = json.arguments().game().get(0);

        assertFalse(argument.applies(WINDOWS, Rule.FeatureSet.none()));
        assertTrue(argument.applies(WINDOWS, Rule.FeatureSet.of("has_custom_resolution")));
    }

    @Test
    @DisplayName("the raw document is kept so unmodelled fields survive")
    void rawDocumentKept() throws Exception {
        VersionJson json = VersionJson.parse(fixture());

        assertTrue(json.raw().has("downloads"));
        assertTrue(json.raw().has("assetIndex"));
        assertEquals("5", json.assets());
    }

    @Test
    @DisplayName("a loader profile reports its parent through inheritsFrom")
    void inheritsFromParsed() throws Exception {
        String profile = """
                {
                  "id": "fabric-loader-0.16.10-1.20.1",
                  "inheritsFrom": "1.20.1",
                  "type": "release",
                  "mainClass": "net.fabricmc.loader.impl.launch.knot.KnotClient"
                }
                """;

        VersionJson json = VersionJson.parse(profile);

        assertEquals("1.20.1", json.inheritsFrom());
        assertFalse(json.isRoot());
    }

    @Test
    @DisplayName("a document without an id is rejected")
    void missingIdRejected() {
        assertThrows(Exception.class, () -> VersionJson.parse("{\"type\": \"release\"}"));
    }

    @Test
    @DisplayName("a non-object root is rejected")
    void nonObjectRootRejected() {
        assertThrows(Exception.class, () -> VersionJson.parse("[]"));
    }
}
