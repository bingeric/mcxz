package io.github.mcxz.app.application;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.filesystem.GameDirectory;
import io.github.mcxz.app.filesystem.StagingArea;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The last gate before an install is called successful.
 *
 * <p>Everything earlier in the pipeline has an optimistic failure mode: a
 * processor can exit {@code 0} without doing its work, a plan can be built from
 * metadata that describes a different version, and a step can write a JSON that
 * a launcher then refuses to read. This class re-checks the result from the
 * outside, using only what is on disk.
 *
 * <p>Three things are checked, in increasing cost:
 *
 * <ol>
 *   <li>The version JSON exists and its {@code id} matches the directory it is
 *       in. A launcher looks a version up by scanning directories, so a mismatch
 *       means the install is invisible even though all the bytes are present.
 *   <li>The client jar and every {@link InstallPlan.ProcessorStep} output exist.
 *       These are produced by steps, so their absence proves a step lied.
 *   <li>Files whose size is known have the right size. Full hash re-verification
 *       of everything is deliberately not done here: the download layer already
 *       verified each file before moving it into place, and re-hashing hundreds of
 *       megabytes on the UI's behalf would make an install feel hung.
 * </ol>
 */
final class InstallVerifier {

    private InstallVerifier() {
    }

    /**
     * Verifies a finished install.
     *
     * @return {@code null} when the install is usable, otherwise the failure
     */
    static AppError verify(InstallPlan plan, GameDirectory gameDirectory) {
        List<String> problems = new ArrayList<>();

        String versionId = plan.versionId();
        String versionJson = VanillaFileCollectorPaths.versionJsonPath(versionId);
        Path jsonPath = gameDirectory.resolve(versionJson);
        String inheritsFrom = null;
        if (!Files.isRegularFile(jsonPath)) {
            problems.add("missing the version manifest " + versionJson);
        } else {
            String declaredId = readTextField(jsonPath, "id");
            if (declaredId == null) {
                problems.add(versionJson + " is not valid JSON");
            } else if (!declaredId.equals(versionId)) {
                // This is the failure that makes an otherwise complete install
                // invisible to a launcher, so it is worth its own message.
                problems.add(versionJson + " declares id " + declaredId
                        + ", which does not match the directory name " + versionId);
            }
            inheritsFrom = readTextField(jsonPath, "inheritsFrom");
        }

        if (plan.loader().isModLoader() && inheritsFrom != null && !inheritsFrom.isBlank()) {
            String baseJsonPath = VanillaFileCollectorPaths.versionJsonPath(inheritsFrom);
            Path baseJson = gameDirectory.resolve(baseJsonPath);
            if (!Files.isRegularFile(baseJson)) {
                problems.add("missing base vanilla manifest " + baseJsonPath);
            } else {
                String baseDeclared = readTextField(baseJson, "id");
                if (!inheritsFrom.equals(baseDeclared)) {
                    problems.add(baseJsonPath + " declares id " + baseDeclared
                            + ", expected " + inheritsFrom);
                }
            }
            String baseJarPath = "versions/" + inheritsFrom + "/" + inheritsFrom + ".jar";
            Path baseJar = gameDirectory.resolve(baseJarPath);
            try {
                if (!Files.isRegularFile(baseJar) || Files.size(baseJar) == 0L) {
                    problems.add("missing or empty base vanilla jar " + baseJarPath);
                }
            } catch (IOException e) {
                problems.add(baseJarPath + " cannot be read");
            }
        }

        for (InstallPlan.InstallStep step : plan.steps()) {
            if (step instanceof InstallPlan.ProcessorStep processor) {
                for (InstallPlan.ProcessedOutput output : processor.outputs()) {
                    Path path = gameDirectory.resolve(output.relativePath());
                    if (!Files.isRegularFile(path)) {
                        problems.add(processor.processorName() + " did not produce "
                                + output.relativePath());
                        continue;
                    }
                    if (output.hasHash()) {
                        String actual = sha1OrNull(path);
                        if (actual == null || !actual.equalsIgnoreCase(output.sha1())) {
                            problems.add(output.relativePath() + " failed content verification");
                        }
                    }
                }
            }
        }

        for (ManagedFile file : plan.files()) {
            Path path = gameDirectory.resolve(file.relativePath());
            if (!Files.isRegularFile(path)) {
                problems.add("missing required file " + file.relativePath());
                continue;
            }
            FileIntegrity integrity = file.integrity();
            if (integrity.hasSize()) {
                try {
                    long size = Files.size(path);
                    if (size != integrity.size()) {
                        problems.add(file.relativePath() + " has the wrong size (expected "
                                + integrity.size() + ", actual " + size + ")");
                    }
                } catch (IOException e) {
                    problems.add(file.relativePath() + " cannot be read");
                }
            }
        }

        if (problems.isEmpty()) {
            return null;
        }
        int shown = Math.min(problems.size(), 6);
        String detail = String.join("; ", problems.subList(0, shown));
        if (problems.size() > shown) {
            detail += "; " + (problems.size() - shown) + " more problem(s)";
        }
        return AppError.translated(ErrorType.VERIFICATION_FAILED,
                "err.install.verifyFailed",
                List.of(problems.size()),
                detail);
    }

    /** Reads the top-level {@code id} of a version JSON, or {@code null}. */
    static String readVersionId(Path jsonPath) {
        return readTextField(jsonPath, "id");
    }

    private static String readTextField(Path jsonPath, String fieldName) {
        try {
            var mapper = io.github.mcxz.app.metadata.MetadataMapper.mapper();
            var node = mapper.readTree(Files.readString(jsonPath, java.nio.charset.StandardCharsets.UTF_8));
            if (node == null || !node.isObject()) {
                return null;
            }
            var field = node.get(fieldName);
            return field == null || !field.isTextual() ? null : field.asText();
        } catch (IOException e) {
            return null;
        }
    }

    private static String sha1OrNull(Path path) {
        try {
            return StagingArea.sha1(path);
        } catch (IOException e) {
            return null;
        }
    }

    /** Path helpers shared with the planning layer. */
    private static final class VanillaFileCollectorPaths {
        static String versionJsonPath(String versionId) {
            return "versions/" + versionId + "/" + versionId + ".json";
        }
    }
}
