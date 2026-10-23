package io.github.mcxz.app.install;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mcxz.app.application.AppContext;
import io.github.mcxz.app.application.AppService;
import io.github.mcxz.app.application.InstallPlanner;
import io.github.mcxz.app.application.InstallProgress;
import io.github.mcxz.app.application.Installer;
import io.github.mcxz.app.domain.LoaderId;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Installs real Minecraft versions into a real directory, over the real network.
 *
 * <p>These tests are the only place in the project that is allowed to touch the
 * internet. They live in their own source set and are excluded from
 * {@code check}/{@code build}, because a CI machine without a working route to
 * Mojang or the mirror would otherwise fail on infrastructure rather than on
 * code.
 *
 * <p>What "passing" means here is deliberately narrow: the installer produced a
 * directory that a launcher can read. It does not claim the game launches.
 */
class RealInstallTest {

    /** Where the user asked for the test installs to live. */
    private static final Path DEFAULT_GAME_DIR = Path.of("D:/mcxz/.test-game");

    private static Path gameDirectory() {
        String override = System.getProperty("mcxz.test.gameDir");
        return Path.of(override == null || override.isBlank()
                ? DEFAULT_GAME_DIR.toString()
                : override).toAbsolutePath();
    }

    private static String version() {
        String override = System.getProperty("mcxz.test.minecraftVersion");
        return override == null || override.isBlank() ? "1.20.1" : override;
    }

    private static LoaderId loader() {
        String override = System.getProperty("mcxz.test.loader");
        if (override == null || override.isBlank()) {
            return LoaderId.VANILLA;
        }
        return LoaderId.fromId(override);
    }

    private static String loaderVersion() {
        String override = System.getProperty("mcxz.test.loaderVersion");
        return override == null || override.isBlank() ? "" : override;
    }

    @Test
    @DisplayName("a real vanilla install produces a directory a launcher can read")
    void vanillaInstall() throws Exception {
        run();
    }

    private void run() throws Exception {
        Path target = gameDirectory();
        LoaderId loader = loader();
        String minecraftVersion = version();
        String wantedLoaderVersion = loaderVersion();

        List<String> log = new ArrayList<>();
        AppContext context = AppContext.create(io.github.mcxz.app.domain.SourceMode.AUTO, line -> {
            synchronized (log) {
                log.add(line);
            }
        });
        AppService service = context.service();

        InstallPlanner.Planned planned;
        try {
            planned = service.plan(target, minecraftVersion, loader, wantedLoaderVersion, true);
        } catch (AppService.AppServiceException e) {
            throw new AssertionError("规划失败: " + e.error().describe(io.github.mcxz.app.i18n.Messages.ENGLISH)
                    + " / " + e.error().detail(), e);
        }
        assertNotNull(planned.plan());
        System.out.println("[install] versionId     = " + planned.plan().versionId());
        System.out.println("[install] minecraft     = " + planned.plan().minecraftVersion());
        System.out.println("[install] loader        = " + planned.plan().loader());
        System.out.println("[install] loaderVersion = " + planned.plan().loaderVersion());
        System.out.println("[install] gameDirectory = " + planned.plan().gameDirectory());
        System.out.println("[install] files         = " + planned.plan().files().size());
        System.out.println("[install] downloadBytes = " + planned.plan().totalDownloadBytes());
        System.out.println("[install] steps         = " + planned.plan().steps().size());
        System.out.println("[install] java          = " + planned.plan().requiredJavaMajor());
        for (io.github.mcxz.app.domain.Note warning : planned.warnings()) {
            System.out.println("[install] warning: " + warning.describe());
        }

        AtomicInteger progressUpdates = new AtomicInteger();
        AtomicBoolean cancelled = new AtomicBoolean(false);
        Installer.Outcome outcome = service.install(planned.plan(), progress -> {
            progressUpdates.incrementAndGet();
            if (progress.phase() == InstallProgress.Phase.DONE
                    || progress.phase() == InstallProgress.Phase.FAILED) {
                System.out.println("[install] progress " + progress.summaryLine());
            }
        }, cancelled);

        System.out.println("[install] ok=" + outcome.ok() + " files=" + outcome.installedFiles()
                + " progressUpdates=" + progressUpdates.get());
        if (outcome.error() != null) {
            System.out.println("[install] error=" + outcome.error().type() + " / "
                    + outcome.error().describe(io.github.mcxz.app.i18n.Messages.ENGLISH) + " / " + outcome.error().detail());
        }
        for (io.github.mcxz.app.domain.Note warning : outcome.warnings()) {
            System.out.println("[install] warning: " + warning.describe());
        }

        if (!outcome.ok()) {
            dumpTail(log);
            throw new AssertionError("安装失败: "
                    + (outcome.error() == null ? "未知" : outcome.error().describe(io.github.mcxz.app.i18n.Messages.ENGLISH))
                    + (outcome.error() == null ? "" : " / " + outcome.error().detail()));
        }

        String versionId = planned.plan().versionId();
        Path versionJson = target.resolve("versions").resolve(versionId).resolve(versionId + ".json");
        assertTrue(Files.isRegularFile(versionJson), "缺少版本 JSON: " + versionJson);
        assertTrue(Files.size(versionJson) > 0, "版本 JSON 是空文件");

        // The JSON's own id must match its directory. A launcher indexes by the id
        // inside the document, so a mismatch makes the version invisible even
        // though every file is present.
        String jsonText = Files.readString(versionJson, StandardCharsets.UTF_8);
        String declaredId = io.github.mcxz.app.metadata.VersionJson.parse(jsonText).id();
        assertEquals(versionId, declaredId, "版本 JSON 的 id 与目录名不一致");

        // The base game jar must exist and be plausibly a jar, not a truncated
        // download that happened to pass an unchecked copy.
        Path baseJar = target.resolve("versions").resolve(minecraftVersion)
                .resolve(minecraftVersion + ".jar");
        assertTrue(Files.isRegularFile(baseJar), "缺少原版 jar: " + baseJar);
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(baseJar.toFile())) {
            assertTrue(zip.size() > 100, "原版 jar 条目过少: " + zip.size());
        }

        // A staged install that failed to commit would leave these behind.
        assertTrue(!Files.isDirectory(target.resolve(".mcxz-staging")),
                "临时目录未被清理: " + target.resolve(".mcxz-staging"));

        StringBuilder sb = new StringBuilder();
        for (io.github.mcxz.app.domain.Note line : outcome.warnings()) {
            sb.append(line.describe()).append('\n');
        }
        System.out.println("[install] RESULT ok versionId=" + versionId
                + " java=" + planned.plan().requiredJavaMajor()
                + " files=" + outcome.installedFiles());

        writeResult(target, planned.plan(), outcome, log);
    }

    /** Leaves a machine-readable summary next to the install for the UI checks. */
    private static void writeResult(
            Path target, io.github.mcxz.app.domain.InstallPlan plan,
            Installer.Outcome outcome, List<String> log) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("versionId=" + plan.versionId());
        lines.add("minecraftVersion=" + plan.minecraftVersion());
        lines.add("loader=" + plan.loader().id());
        lines.add("loaderVersion=" + plan.loaderVersion());
        lines.add("gameDirectory=" + plan.gameDirectory());
        lines.add("files=" + plan.files().size());
        lines.add("downloadedBytes=" + plan.totalDownloadBytes());
        lines.add("requiredJavaMajor=" + plan.requiredJavaMajor());
        lines.add("ok=" + outcome.ok());
        lines.add("installedFiles=" + outcome.installedFiles());
        Files.write(target.resolve("mcxz-install.txt"), lines, StandardCharsets.UTF_8);
        synchronized (log) {
            Files.write(target.resolve("mcxz-install.log"), log, StandardCharsets.UTF_8);
        }
    }

    private static void dumpTail(List<String> log) {
        synchronized (log) {
            int from = Math.max(0, log.size() - 40);
            for (int i = from; i < log.size(); i++) {
                System.out.println("[log] " + log.get(i));
            }
        }
    }
}
