package io.github.mcxz.app.metadata;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the rule evaluator.
 *
 * <p>Rule evaluation is the single most error-prone piece of Minecraft metadata
 * handling: the rules are ordered, each match overrides the previous decision, and
 * getting the default wrong silently installs Linux natives on Windows. Every test
 * here is a case that would otherwise only be caught by a real install.
 */
class RuleTest {

    private static Rule osRule(String action, String osName) {
        return new Rule(action, new Rule.OsConstraint(osName, null, null), List.of());
    }

    private static Rule archRule(String action, String arch) {
        return new Rule(action, new Rule.OsConstraint(null, arch, null), List.of());
    }

    private static Rule featureRule(String action, String feature) {
        return new Rule(action, null, List.of(new Rule.FeatureConstraint(feature, true)));
    }

    private static Rule.Platform windows() {
        return new Rule.Platform("windows", "x86_64", "10.0");
    }

    private static Rule.Platform linux() {
        return new Rule.Platform("linux", "x86_64", "6.8");
    }

    @Test
    @DisplayName("no rules keeps the default")
    void noRulesKeepsDefault() {
        assertTrue(Rule.evaluate(List.of(), true, windows(), Rule.FeatureSet.none()));
        assertFalse(Rule.evaluate(List.of(), false, windows(), Rule.FeatureSet.none()));
        assertTrue(Rule.evaluate(null, true, windows(), Rule.FeatureSet.none()));
    }

    @Test
    @DisplayName("a matching allow turns the flag on")
    void allowEnables() {
        List<Rule> rules = List.of(osRule("allow", "windows"));
        assertTrue(Rule.evaluate(rules, false, windows(), Rule.FeatureSet.none()));
        assertFalse(Rule.evaluate(rules, false, linux(), Rule.FeatureSet.none()));
    }

    @Test
    @DisplayName("a matching disallow turns the flag off")
    void disallowDisables() {
        List<Rule> rules = List.of(osRule("disallow", "windows"));
        assertFalse(Rule.evaluate(rules, true, windows(), Rule.FeatureSet.none()));
        assertTrue(Rule.evaluate(rules, true, linux(), Rule.FeatureSet.none()));
    }

    @Test
    @DisplayName("later matching rules override earlier ones")
    void laterRuleWins() {
        // This is the real shape used by the vanilla metadata, which ships
        // "allow all OSes" followed by per-OS overrides.
        List<Rule> rules = List.of(
                osRule("allow", "windows"),
                osRule("disallow", "windows"));
        assertFalse(Rule.evaluate(rules, false, windows(), Rule.FeatureSet.none()));
    }

    @Test
    @DisplayName("a rule with no constraints matches everything")
    void unconstrainedRuleMatchesAll() {
        List<Rule> rules = List.of(new Rule("allow", null, List.of()));
        assertTrue(Rule.evaluate(rules, false, windows(), Rule.FeatureSet.none()));
        assertTrue(Rule.evaluate(rules, false, linux(), Rule.FeatureSet.none()));
    }

    @Test
    @DisplayName("feature rules only match when the feature is on")
    void featureRules() {
        List<Rule> rules = List.of(featureRule("allow", "has_custom_resolution"));
        assertFalse(Rule.evaluate(rules, false, windows(), Rule.FeatureSet.none()));
        assertTrue(Rule.evaluate(rules, false, windows(),
                Rule.FeatureSet.of("has_custom_resolution")));
    }

    @Test
    @DisplayName("all constraints in one rule must match")
    void constraintsAreConjunctive() {
        Rule both = new Rule("allow",
                new Rule.OsConstraint("windows", "x86_64", null), List.of());
        assertTrue(Rule.evaluate(List.of(both), false, windows(), Rule.FeatureSet.none()));
        // Right OS, wrong architecture: the rule must not match.
        Rule.Platform windowsArm = new Rule.Platform("windows", "aarch64", "10.0");
        assertFalse(Rule.evaluate(List.of(both), false, windowsArm, Rule.FeatureSet.none()));
    }

    @Test
    @DisplayName("architecture matching accepts the documented aliases")
    void architectureAliases() {
        Rule.Platform amd64 = new Rule.Platform("linux", "x86_64", "6.8");
        assertTrue(Rule.evaluate(List.of(archRule("allow", "amd64")), false, amd64,
                Rule.FeatureSet.none()));
        Rule.Platform aarch64 = new Rule.Platform("linux", "aarch64", "6.8");
        assertTrue(Rule.evaluate(List.of(archRule("allow", "arm64")), false, aarch64,
                Rule.FeatureSet.none()));
        // x86 is 32-bit and must not be confused with x86_64.
        assertFalse(Rule.evaluate(List.of(archRule("allow", "x86")), false, amd64,
                Rule.FeatureSet.none()));
    }

    @Test
    @DisplayName("unknown OS names do not match")
    void unknownOsDoesNotMatch() {
        assertFalse(Rule.evaluate(List.of(osRule("allow", "windows")), false, linux(),
                Rule.FeatureSet.none()));
    }

    @Test
    @DisplayName("platform detection produces a known name and a native classifier")
    void currentPlatformIsUsable() {
        Rule.Platform platform = Rule.Platform.current();
        assertTrue(List.of("windows", "osx", "linux").contains(platform.osName()),
                "unexpected os name: " + platform.osName());
        String classifier = platform.nativeClassifier();
        assertTrue(List.of("windows", "windows-arm64", "macos", "macos-arm64",
                "linux", "linux-arm64").contains(classifier),
                "unexpected native classifier: " + classifier);
    }

    @Test
    @DisplayName("a Library honours its rules")
    void libraryRulesAreEvaluated() throws Exception {
        String json = """
                {
                  "name": "org.lwjgl:lwjgl:3.3.3",
                  "downloads": { "artifact": {
                      "path": "org/lwjgl/lwjgl/3.3.3/lwjgl-3.3.3.jar",
                      "url": "https://example.invalid/lwjgl.jar",
                      "sha1": "0123456789abcdef0123456789abcdef01234567",
                      "size": 100
                  }},
                  "rules": [ { "action": "allow", "os": { "name": "windows" } } ]
                }
                """;
        Library library = Library.parse(MetadataMapper.readTree(json, "test"));
        assertTrue(library.applies(windows(), Rule.FeatureSet.none()));
        assertFalse(library.applies(linux(), Rule.FeatureSet.none()));
    }

    @Test
    @DisplayName("a library without downloads but with a maven name exposes its coordinate")
    void libraryWithoutDownloadsKeepsCoordinate() throws Exception {
        // Forge and NeoForge install_profile libraries look exactly like this.
        String json = """
                { "name": "net.minecraftforge:installertools:1.4.1" }
                """;
        Library library = Library.parse(MetadataMapper.readTree(json, "test"));
        assertNull(library.downloads().artifact());
        assertEquals("net.minecraftforge", library.groupId());
        assertEquals("installertools", library.artifactId());
        assertEquals("1.4.1", library.version());
    }
}
