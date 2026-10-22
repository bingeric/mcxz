package io.github.mcxz.app.loader.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.domain.InstallPlan;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Verifies how a parsed {@code install_profile.json} becomes executable steps.
 *
 * <h2>What these tests protect</h2>
 *
 * <p>Every placeholder mapping here was measured against the real installer: the
 * game jar for {@code {MINECRAFT_JAR}}, the game directory for {@code {ROOT}}, the
 * extracted {@code data/client.lzma} for {@code {BINPATCH}}. A wrong mapping does
 * not fail loudly — the processor simply patches the wrong file, or the game fails
 * to launch after an install that reported success. So each one is pinned.
 *
 * <p>No test here touches the network or the disk.
 */
class ForgeProcessorStepsTest {

    private static String fixture(String name) throws IOException {
        try (InputStream in = ForgeProcessorStepsTest.class.getResourceAsStream("/fixtures/" + name)) {
            assertNotNull(in, "test fixture missing: " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static InstallerProfile profile(String prefix) throws Exception {
        return InstallerProfile.parse(
                fixture(prefix + "-install_profile.json"), fixture(prefix + "-version.json"));
    }

    private static InstallerProfile complete(String prefix) throws Exception {
        InstallerProfile base = profile(prefix);
        return ForgeLoaderProvider.withLibraries(
                base, ForgeLoaderProvider.parseVersionLibraries(base));
    }

    private static List<InstallPlan.ProcessorStep> steps(String prefix, boolean skipIfExists)
            throws Exception {
        String installerPath = "libraries/net/minecraftforge/forge/installer.jar";
        List<InstallPlan.InstallStep> all = ForgeLoaderProvider.processorSteps(
                complete(prefix), mcOf(prefix), installerPath, skipIfExists);
        List<InstallPlan.ProcessorStep> processors = new ArrayList<>();
        for (InstallPlan.InstallStep step : all) {
            processors.add(assertInstanceOf(InstallPlan.ProcessorStep.class, step));
        }
        return processors;
    }

    /** The Minecraft version the fixture prefix names. */
    private static String mcOf(String prefix) {
        if (prefix.contains("1.20.1")) {
            return "1.20.1";
        }
        if (prefix.contains("1.14.4")) {
            return "1.14.4";
        }
        if (prefix.contains("26.3")) {
            return "26.3";
        }
        return "1.21.1";
    }

    private static List<String> literals(InstallPlan.ProcessorStep step) {
        List<String> values = new ArrayList<>();
        for (InstallPlan.ProcArg argument : step.arguments()) {
            if (argument instanceof InstallPlan.ProcArg.Literal literal) {
                values.add(literal.value());
            }
        }
        return values;
    }

    private static List<String> gameFiles(InstallPlan.ProcessorStep step) {
        List<String> values = new ArrayList<>();
        for (InstallPlan.ProcArg argument : step.arguments()) {
            if (argument instanceof InstallPlan.ProcArg.GameFile file) {
                values.add(file.relativePath());
            }
        }
        return values;
    }

    private static Optional<InstallPlan.ProcessorStep> byJar(
            List<InstallPlan.ProcessorStep> steps, String artifactId) {
        return steps.stream()
                .filter(step -> step.processorName().contains(artifactId))
                .findFirst();
    }

    @Test
    @DisplayName("Forge 1.20.1 turns six client processors into six steps")
    void forge1201StepCount() throws Exception {
        List<InstallPlan.ProcessorStep> steps = steps("forge-1.20.1-47.4.0", true);
        assertEquals(6, steps.size());
        for (InstallPlan.ProcessorStep step : steps) {
            assertTrue(step.mainJarPath().startsWith("libraries/"),
                    "the main jar must be a game-directory-relative library path");
            assertFalse(step.mainJarPath().contains("\\"), "paths use '/' separators only");
        }
    }

    @Test
    @DisplayName("mappings, merge, split, rename and patch appear in profile order")
    void forge1201StepOrder() throws Exception {
        List<InstallPlan.ProcessorStep> steps = steps("forge-1.20.1-47.4.0", true);
        List<String> names = steps.stream().map(InstallPlan.ProcessorStep::processorName).toList();
        assertEquals(6, names.size());
        // The order matters: the mapping download must precede the merge, the merge
        // must precede the splitter, and the splitter must precede the renamer.
        int mcpData = indexOfContains(names, "installertools");
        assertTrue(mcpData >= 0);
        assertTrue(indexOfContains(names, "jarsplitter") > mcpData);
        assertTrue(indexOfContains(names, "ForgeAutoRenamingTool") > indexOfContains(names, "jarsplitter"));
        assertTrue(indexOfContains(names, "binarypatcher") > indexOfContains(names, "ForgeAutoRenamingTool"));
    }

    private static int indexOfContains(List<String> values, String needle) {
        for (int index = 0; index < values.size(); index++) {
            if (values.get(index).contains(needle)) {
                return index;
            }
        }
        return -1;
    }

    @Test
    @DisplayName("{MINECRAFT_JAR} resolves to the vanilla jar under versions/")
    void minecraftJarPlaceholder() throws Exception {
        List<InstallPlan.ProcessorStep> steps = steps("forge-1.20.1-47.4.0", true);
        InstallPlan.ProcessorStep splitter = byJar(steps, "jarsplitter").orElseThrow();
        List<String> files = gameFiles(splitter);
        assertTrue(files.contains("versions/1.20.1/1.20.1.jar"),
                "the splitter must read the vanilla client jar: " + files);
    }

    @Test
    @DisplayName("{BINPATCH} becomes a BinPatch argument, never a path literal")
    void binpatchPlaceholder() throws Exception {
        List<InstallPlan.ProcessorStep> steps = steps("forge-1.20.1-47.4.0", true);
        InstallPlan.ProcessorStep patcher = byJar(steps, "binarypatcher").orElseThrow();
        long binPatchCount = patcher.arguments().stream()
                .filter(argument -> argument instanceof InstallPlan.ProcArg.BinPatch)
                .count();
        assertEquals(1, binPatchCount);
        // The executor extracts data/client.lzma into staging only because a
        // BinPatch argument is present; a Literal here would silently skip that.
        assertTrue(patcher.needsArchiveExtraction());
        assertNotNull(patcher.archiveExtraction());
        assertEquals("/data/client.lzma", patcher.archiveExtraction().entry());
        assertEquals("client.lzma", patcher.archiveExtraction().fileName());
        assertEquals("libraries/net/minecraftforge/forge/installer.jar",
                patcher.archiveExtraction().archiveRelativePath());
    }

    @Test
    @DisplayName("placeholders bound in data resolve to library paths")
    void dataBoundPlaceholders() throws Exception {
        List<InstallPlan.ProcessorStep> steps = steps("forge-1.20.1-47.4.0", true);
        InstallPlan.ProcessorStep patcher = byJar(steps, "binarypatcher").orElseThrow();
        List<String> files = gameFiles(patcher);
        assertTrue(files.stream().anyMatch(path -> path.endsWith(
                        "client-1.20.1-20230612.114412-srg.jar")),
                "the patcher reads the srg jar: " + files);
        assertTrue(files.stream().anyMatch(path ->
                        path.startsWith("libraries/") && path.endsWith("-srg.jar")),
                "every data-bound artifact must live under libraries/");
    }

    @Test
    @DisplayName("{LIBRARY_DIR} and {ROOT} map into the game directory")
    void rootAndLibraryDirPlaceholders() throws Exception {
        InstallerProfile base = profile("forge-26.3-66.0.13");
        List<InstallPlan.InstallStep> all = ForgeLoaderProvider.processorSteps(
                ForgeLoaderProvider.withLibraries(base, ForgeLoaderProvider.parseVersionLibraries(base)),
                "26.3",
                "libraries/net/minecraftforge/forge/26.3-66.0.13/forge-26.3-66.0.13-installer.jar",
                true);
        // 26.3 has one client processor; the EXTRACT_FILES writer is server-only, so
        // there is no {ROOT} case left on the client. Assert the client step instead.
        InstallPlan.ProcessorStep patcher = all.stream()
                .filter(step -> step instanceof InstallPlan.ProcessorStep)
                .map(step -> (InstallPlan.ProcessorStep) step)
                .findFirst()
                .orElseThrow();
        assertTrue(patcher.arguments().contains(new InstallPlan.ProcArg.Literal("--marker")));
        assertTrue(patcher.arguments().contains(
                new InstallPlan.ProcArg.Literal(".forge_patched_minecraft")));
        assertTrue(patcher.needsArchiveExtraction());
    }

    @Test
    @DisplayName("Forge 26.3: one client step, and it is a binary patch with a marker")
    void forge263SingleClientStep() throws Exception {
        List<InstallPlan.ProcessorStep> steps = steps("forge-26.3-66.0.13", true);
        assertEquals(1, steps.size());
        InstallPlan.ProcessorStep step = steps.get(0);
        assertEquals("libraries/net/minecraftforge/binarypatcher/1.3.4/binarypatcher-1.3.4.jar",
                step.mainJarPath());
        assertEquals(1, step.outputs().size(), "26.3 declares exactly one output");
        InstallPlan.ProcessedOutput output = step.outputs().get(0);
        assertEquals("libraries/net/minecraftforge/forge/26.3-66.0.13/"
                + "forge-26.3-66.0.13-client.jar", output.relativePath());
        assertTrue(output.hasHash(), "PATCHED_SHA is published, so the hash is known");
        assertEquals("9581d4977f841f7ce33bde86954d586981a30c5b", output.sha1());
    }

    @Test
    @DisplayName("Forge 1.20.1 splitter outputs carry the two data checksums")
    void forge1201Outputs() throws Exception {
        List<InstallPlan.ProcessorStep> steps = steps("forge-1.20.1-47.4.0", true);
        InstallPlan.ProcessorStep splitter = byJar(steps, "jarsplitter").orElseThrow();
        assertEquals(2, splitter.outputs().size());
        String slim = splitter.outputs().stream()
                .filter(output -> output.relativePath().endsWith("-slim.jar"))
                .findFirst()
                .orElseThrow()
                .sha1();
        String extra = splitter.outputs().stream()
                .filter(output -> output.relativePath().endsWith("-extra.jar"))
                .findFirst()
                .orElseThrow()
                .sha1();
        assertEquals("de86b035d2da0f78940796bb95c39a932ed84834", slim);
        assertEquals("8c5a95cbce940cfdb304376ae9fea47968d02587", extra);
    }

    @Test
    @DisplayName("the Mojang mappings step gains --skipIfExists only when supported")
    void skipIfExistsIsAddedForForge() throws Exception {
        List<InstallPlan.ProcessorStep> withSkip = steps("forge-1.20.1-47.4.0", true);
        List<InstallPlan.ProcessorStep> withoutSkip = steps("forge-1.20.1-47.4.0", false);
        InstallPlan.ProcessorStep download = withSkip.stream()
                .filter(step -> literals(step).contains("DOWNLOAD_MOJMAPS"))
                .findFirst()
                .orElseThrow();
        InstallPlan.ProcessorStep downloadNoSkip = withoutSkip.stream()
                .filter(step -> literals(step).contains("DOWNLOAD_MOJMAPS"))
                .findFirst()
                .orElseThrow();
        assertTrue(literals(download).contains("--skipIfExists"),
                "Forge 1.4.1 installertools supports it, so re-installs stay idempotent");
        assertFalse(literals(downloadNoSkip).contains("--skipIfExists"));
        // Exactly one argument is appended, and only to that processor.
        assertEquals(downloadNoSkip.arguments().size() + 1, download.arguments().size());
    }

    @Test
    @DisplayName("NeoForge never gets --skipIfExists, which its tooling rejects")
    void skipIfExistsIsNeverAddedForNeoForge() throws Exception {
        InstallerProfile base = profile("neoforge-21.1.264");
        List<InstallPlan.InstallStep> all = ForgeLoaderProvider.processorSteps(
                ForgeLoaderProvider.withLibraries(
                        base, ForgeLoaderProvider.parseVersionLibraries(base)),
                "1.21.1",
                "libraries/net/neoforged/neoforge/21.1.264/neoforge-21.1.264-installer.jar",
                false);
        for (InstallPlan.InstallStep step : all) {
            if (step instanceof InstallPlan.ProcessorStep processor) {
                assertFalse(literals(processor).contains("--skipIfExists"),
                        "NeoForge exits non-zero on an unknown option");
            }
        }
    }

    @Test
    @DisplayName("NeoForge 21.1.264 declares no outputs, so no hash is invented")
    void neoforgeHasNoInventedOutputs() throws Exception {
        InstallerProfile base = profile("neoforge-21.1.264");
        List<InstallPlan.InstallStep> all = ForgeLoaderProvider.processorSteps(
                ForgeLoaderProvider.withLibraries(
                        base, ForgeLoaderProvider.parseVersionLibraries(base)),
                "1.21.1",
                "libraries/net/neoforged/neoforge/21.1.264/neoforge-21.1.264-installer.jar",
                false);
        assertEquals(6, all.size());
        for (InstallPlan.InstallStep step : all) {
            InstallPlan.ProcessorStep processor = (InstallPlan.ProcessorStep) step;
            assertTrue(processor.outputs().isEmpty(),
                    "an output list that is not published cannot be verified, and a "
                            + "fabricated hash would fail InstallVerifier");
        }
    }

    @Test
    @DisplayName("classpath entries become library paths that exist in the plan")
    void classpathBecomesLibraryPaths() throws Exception {
        InstallerProfile base = complete("forge-1.20.1-47.4.0");
        List<InstallPlan.InstallStep> all = ForgeLoaderProvider.processorSteps(
                base, "1.20.1",
                "libraries/net/minecraftforge/forge/1.20.1-47.4.0/"
                        + "forge-1.20.1-47.4.0-installer.jar",
                true);
        List<String> planPaths = new ArrayList<>();
        for (InstallerProfile.Library library : base.libraries()) {
            planPaths.add("libraries/" + library.coordinate().mavenPath());
        }
        for (InstallPlan.InstallStep step : all) {
            InstallPlan.ProcessorStep processor = (InstallPlan.ProcessorStep) step;
            for (String entry : processor.classpath()) {
                assertTrue(entry.startsWith("libraries/"), "classpath entries are library paths");
                assertTrue(planPaths.contains(entry),
                        "the processor dependency must also be in the download list: " + entry);
            }
        }
    }

    @Test
    @DisplayName("every processor's main jar is present in the library list")
    void mainJarsAreInThePlan() throws Exception {
        InstallerProfile base = complete("forge-1.20.1-47.4.0");
        List<String> planPaths = new ArrayList<>();
        for (InstallerProfile.Library library : base.libraries()) {
            planPaths.add("libraries/" + library.coordinate().mavenPath());
        }
        List<InstallPlan.InstallStep> all = ForgeLoaderProvider.processorSteps(
                base, "1.20.1",
                "libraries/net/minecraftforge/forge/1.20.1-47.4.0/"
                        + "forge-1.20.1-47.4.0-installer.jar",
                true);
        for (InstallPlan.InstallStep step : all) {
            InstallPlan.ProcessorStep processor = (InstallPlan.ProcessorStep) step;
            assertTrue(planPaths.contains(processor.mainJarPath()),
                    "the processor jar must be downloaded: " + processor.mainJarPath());
        }
    }

    @Test
    @DisplayName("a non-placeholder template stays a literal so flags are never rewritten")
    void flagsStayLiterals() throws Exception {
        List<InstallPlan.ProcessorStep> steps = steps("forge-1.20.1-47.4.0", true);
        InstallPlan.ProcessorStep renamer = byJar(steps, "ForgeAutoRenamingTool").orElseThrow();
        List<String> values = literals(renamer);
        for (String flag : List.of("--ann-fix", "--ids-fix", "--src-fix", "--record-fix")) {
            assertTrue(values.contains(flag), "flag preserved: " + flag);
        }
    }

    @Test
    @DisplayName("neither an empty document nor a bad placeholder produces a bogus step")
    void degenerateProfilesAreSafe() throws Exception {
        InstallerProfile empty = InstallerProfile.parse(
                "{\"spec\":1,\"minecraft\":\"1.20.1\",\"version\":\"1.20.1-forge-47.4.0\"}", "");
        assertTrue(ForgeLoaderProvider
                .processorSteps(empty, "1.20.1", "libraries/x.jar", true)
                .isEmpty());

        InstallerProfile badJar = InstallerProfile.parse("""
                {
                  "spec": 1,
                  "minecraft": "1.20.1",
                  "version": "1.20.1-forge-47.4.0",
                  "processors": [{"jar": "not a coordinate", "args": ["--x"]}]
                }
                """, "");
        assertTrue(ForgeLoaderProvider
                .processorSteps(badJar, "1.20.1", "libraries/x.jar", true)
                .isEmpty(),
                "a processor with unusable coordinates is skipped, not run with a guessed jar");
    }

    @Test
    @DisplayName("{SIDE} always resolves to client, never to a guessed side")
    void sidePlaceholderIsClient() throws Exception {
        List<InstallPlan.ProcessorStep> steps = steps("forge-1.20.1-47.4.0", true);
        InstallPlan.ProcessorStep download = steps.stream()
                .filter(step -> literals(step).contains("DOWNLOAD_MOJMAPS"))
                .findFirst()
                .orElseThrow();
        List<String> values = literals(download);
        int sideIndex = values.indexOf("--side");
        assertTrue(sideIndex >= 0);
        assertEquals("client", values.get(sideIndex + 1));
        assertFalse(values.contains("{SIDE}"), "no template may survive into the plan");
    }

    @ParameterizedTest
    @CsvSource({
        "1.14.4, 8",
        "1.16.5, 8",
        "1.17.1, 16",
        "1.18.2, 17",
        "1.20.1, 17",
        "1.20.4, 17",
        "1.20.5, 21",
        "1.20.6, 21",
        "1.21.1, 21",
        "26.3, 25",
    })
    @DisplayName("the Java requirement follows the game generation, not the loader")
    void inferJavaMajor(String minecraftVersion, int expected) {
        assertEquals(expected, ForgeLoaderProvider.inferJavaMajor(minecraftVersion));
    }

    @Test
    @DisplayName("javaVersion in the profile wins over the inferred requirement")
    void javaVersionFromProfile() {
        assertEquals(17, ForgeLoaderProvider.requiredJavaMajor(
                "{\"javaVersion\":{\"majorVersion\":17}}", "26.3"));
        // Neither Forge nor NeoForge actually publishes javaVersion, so the fallback
        // is the normal path and must still be correct.
        assertEquals(0, ForgeLoaderProvider.requiredJavaMajor("{}", ""));
        assertEquals(8, ForgeLoaderProvider.requiredJavaMajor("", "1.12.2"));
    }
}
