package io.github.mcxz.app.domain;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A complete, reviewable description of an install before anything is written.
 *
 * <p>Everything the install will do is here: which version id will appear under
 * {@code versions/}, which files must exist, and which loader steps must run.
 * Building the plan is pure (no downloads, no writes) so that the UI can show
 * the user exactly what will happen, and so that a plan can be inspected in tests
 * without a network.
 *
 * @param versionId the id of the directory created under {@code versions/}
 * @param minecraftVersion the base Minecraft version being installed
 * @param loader the loader being installed on top of it
 * @param loaderVersion the loader's own version string, or empty for
 *     {@link LoaderId#VANILLA}
 * @param gameDirectory absolute, normalised target game directory
 * @param files every file that must exist after a successful install
 * @param steps ordered post-download steps (loader installation, etc.)
 * @param requiredJavaMajor the minimum Java feature release the installed game
 *     needs in order to run; {@code 0} when unknown
 */
public record InstallPlan(
        String versionId,
        String minecraftVersion,
        LoaderId loader,
        String loaderVersion,
        Path gameDirectory,
        List<ManagedFile> files,
        List<InstallStep> steps,
        int requiredJavaMajor) {

    public InstallPlan {
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(minecraftVersion, "minecraftVersion");
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(gameDirectory, "gameDirectory");
        Objects.requireNonNull(files, "files");
        Objects.requireNonNull(steps, "steps");
        loaderVersion = loaderVersion == null ? "" : loaderVersion;
        if (versionId.isBlank()) {
            throw new IllegalArgumentException("versionId must not be blank");
        }
        if (!gameDirectory.isAbsolute()) {
            // A relative game directory would resolve against the process CWD,
            // which differs between GUI launch and CLI launch.
            throw new IllegalArgumentException(
                    "gameDirectory must be absolute: " + gameDirectory);
        }
        if (gameDirectory.normalize().equals(gameDirectory.getRoot())) {
            throw new IllegalArgumentException("refusing to install into a filesystem root");
        }
        if (loader.isModLoader() && loaderVersion.isBlank()) {
            throw new IllegalArgumentException(
                    "loaderVersion is required when loader is " + loader);
        }
        if (!loader.isModLoader() && !loaderVersion.isBlank()) {
            throw new IllegalArgumentException(
                    "loaderVersion must be empty for VANILLA, was: " + loaderVersion);
        }
        files = List.copyOf(files);
        steps = List.copyOf(steps);
        if (files.isEmpty()) {
            throw new IllegalArgumentException("an install plan must contain at least one file");
        }
        if (requiredJavaMajor < 0) {
            throw new IllegalArgumentException("requiredJavaMajor must be >= 0");
        }
    }

    /** Distinct files, de-duplicated case-insensitively. Order is preserved. */
    public List<ManagedFile> distinctFiles() {
        java.util.LinkedHashMap<String, ManagedFile> seen = new java.util.LinkedHashMap<>();
        for (ManagedFile file : files) {
            seen.putIfAbsent(file.deduplicationKey(), file);
        }
        return List.copyOf(seen.values());
    }

    public long totalDownloadBytes() {
        long total = 0;
        for (ManagedFile file : distinctFiles()) {
            if (file.isDownloadable() && file.integrity().hasSize()) {
                total += file.integrity().size();
            }
        }
        return total;
    }

    /** A step that runs after all files are downloadable. */
    public sealed interface InstallStep
            permits VerifyStep, WriteTextStep, ProcessorStep {
        String describe();
    }

    /**
     * A file a {@link ProcessorStep} is expected to produce.
     *
     * <p>The expected SHA-1 is carried so that a processor whose exit code lies
     * cannot be mistaken for a success. Forge's {@code DOWNLOAD_MOJMAPS} swallows
     * task-level option errors and still exits {@code 0} (verified against the
     * 1.20.1 installer), so the exit code alone proves nothing.
     *
     * @param relativePath path relative to the game directory, {@code /} separated
     * @param sha1 expected hex SHA-1, or empty when the profile publishes none
     */
    public record ProcessedOutput(String relativePath, String sha1) {
        public ProcessedOutput {
            Objects.requireNonNull(relativePath, "relativePath");
            sha1 = sha1 == null ? "" : sha1.trim().toLowerCase(Locale.ROOT);
            if (relativePath.isBlank()) {
                throw new IllegalArgumentException("relativePath must not be blank");
            }
            if (relativePath.contains("\\") || relativePath.startsWith("/")) {
                throw new IllegalArgumentException(
                        "relativePath must be relative and '/' separated: " + relativePath);
            }
            if (!sha1.isEmpty() && !sha1.matches("[0-9a-f]{40}")) {
                throw new IllegalArgumentException("sha1 must be 40 hex chars, was: " + sha1);
            }
        }

        public boolean hasHash() {
            return !sha1.isEmpty();
        }
    }

    /**
     * One argument passed to a {@link ProcessorStep}.
     *
     * <p>Arguments are typed rather than plain strings because the executor must
     * know which ones are file paths. Forge passes flags ({@code --task}),
     * enumerations ({@code --side client}), and paths in the same positional list;
     * guessing by inspecting the string would be wrong the day a version number
     * happens to look like a path.
     *
     * <p>Paths stay relative to the game directory, exactly like
     * {@link ManagedFile#relativePath()}, so a plan remains reviewable and
     * testable without a real install directory. Converting to absolute paths is
     * the executor's single, explicit job.
     */
    public sealed interface ProcArg
            permits ProcArg.Literal, ProcArg.GameFile, ProcArg.BinPatch {

        /** A verbatim argument: a flag, a task name, a version, a side. */
        record Literal(String value) implements ProcArg {
            public Literal {
                Objects.requireNonNull(value, "value");
            }
        }

        /** A file inside the game directory, resolved to an absolute path. */
        record GameFile(String relativePath) implements ProcArg {
            public GameFile {
                Objects.requireNonNull(relativePath, "relativePath");
                if (relativePath.isBlank()) {
                    throw new IllegalArgumentException("relativePath must not be blank");
                }
                if (relativePath.contains("\\") || relativePath.startsWith("/")) {
                    throw new IllegalArgumentException(
                            "relativePath must be relative and '/' separated: " + relativePath);
                }
            }
        }

        /** The binary patch extracted from the installer jar just before this step. */
        record BinPatch() implements ProcArg {
        }
    }

    /**
     * Extracts one entry from a jar that the plan already places in the game directory.
     *
     * <p>Forge/NeoForge installation needs the binary patch ({@code data/client.lzma})
     * that ships inside the installer jar. It is not a Maven artifact, so it cannot
     * be modelled as a {@link ManagedFile}; it is materialised into the staging area
     * right before the processor that consumes it.
     *
     * @param archiveRelativePath game-directory-relative path of the jar to read
     * @param entry entry name inside that jar, e.g. {@code /data/client.lzma}
     * @param fileName bare name for the extracted temporary file
     */
    public record JarEntryExtraction(String archiveRelativePath, String entry, String fileName) {
        public JarEntryExtraction {
            Objects.requireNonNull(archiveRelativePath, "archiveRelativePath");
            Objects.requireNonNull(entry, "entry");
            Objects.requireNonNull(fileName, "fileName");
            if (archiveRelativePath.isBlank() || entry.isBlank() || fileName.isBlank()) {
                throw new IllegalArgumentException("archive entry fields must not be blank");
            }
            if (fileName.contains("/") || fileName.contains("\\") || fileName.contains("..")) {
                throw new IllegalArgumentException(
                        "fileName must be a bare file name: " + fileName);
            }
        }
    }

    /**
     * Runs one Forge/NeoForge post-processing step.
     *
     * <p>The processor jars are ordinary Maven artifacts listed by the installer
     * profile, so they are downloaded by the normal download layer and then run as
     * child JVMs. The main class is read from the jar manifest at run time rather
     * than hard-coded, so a processor upgrade cannot silently break us.
     *
     * @param processorName short label for the UI and logs
     * @param mainJarPath game-directory-relative path of the jar to run
     * @param classpath extra game-directory-relative jars, excluding the main jar
     * @param arguments arguments in order
     * @param outputs files this processor must produce
     * @param archiveExtraction entry to extract before running, or {@code null}
     */
    public record ProcessorStep(
            String processorName,
            String mainJarPath,
            List<String> classpath,
            List<ProcArg> arguments,
            List<ProcessedOutput> outputs,
            JarEntryExtraction archiveExtraction) implements InstallStep {

        public ProcessorStep {
            Objects.requireNonNull(processorName, "processorName");
            Objects.requireNonNull(mainJarPath, "mainJarPath");
            Objects.requireNonNull(arguments, "arguments");
            Objects.requireNonNull(outputs, "outputs");
            classpath = classpath == null ? List.of() : List.copyOf(classpath);
            arguments = List.copyOf(arguments);
            outputs = List.copyOf(outputs);
            if (processorName.isBlank()) {
                throw new IllegalArgumentException("processorName must not be blank");
            }
            if (mainJarPath.isBlank()) {
                throw new IllegalArgumentException("mainJarPath must not be blank");
            }
            if (mainJarPath.contains("\\") || mainJarPath.startsWith("/")) {
                throw new IllegalArgumentException(
                        "mainJarPath must be relative and '/' separated: " + mainJarPath);
            }
        }

        /** Whether this step needs the installer jar's embedded entry on disk. */
        public boolean needsArchiveExtraction() {
            if (archiveExtraction == null) {
                return false;
            }
            for (ProcArg argument : arguments) {
                if (argument instanceof ProcArg.BinPatch) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public String describe() {
            return processorName;
        }
    }

    /**
     * Writes a metadata document the plan itself produced.
     *
     * <p>Version JSONs are generated during planning, not downloaded, so they need
     * a step. Carrying the content inside the plan keeps the plan reviewable and
     * makes it possible to assert on the exact bytes in a test without touching
     * the network.
     *
     * @param relativePath target path relative to the game directory, {@code /}
     *     separated
     * @param content the exact text to write, UTF-8
     * @param description what this document is, as a translatable note; the plan is
     *     built before the user has necessarily picked a language, and it is
     *     rendered only when shown
     */
    public record WriteTextStep(String relativePath, String content, Note description)
            implements InstallStep {
        public WriteTextStep {
            Objects.requireNonNull(relativePath, "relativePath");
            Objects.requireNonNull(content, "content");
            if (relativePath.isBlank()) {
                throw new IllegalArgumentException("relativePath must not be blank");
            }
            if (relativePath.contains("\\") || relativePath.startsWith("/")) {
                throw new IllegalArgumentException(
                        "relativePath must be relative and '/' separated: " + relativePath);
            }
            description = description == null ? Note.of("step.writeFile", relativePath) : description;
        }

        @Override
        public String describe() {
            return description.describe();
        }
    }

    /** Verifies that specific files exist with the expected integrity. */
    public record VerifyStep(List<ManagedFile> required) implements InstallStep {
        public VerifyStep {
            required = List.copyOf(required);
        }

        @Override
        public String describe() {
            return Note.of("step.verifyCount", required.size()).describe();
        }
    }
}
