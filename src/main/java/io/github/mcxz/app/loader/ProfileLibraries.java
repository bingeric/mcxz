package io.github.mcxz.app.loader;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.domain.Note;
import io.github.mcxz.app.metadata.MavenCoordinates;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the {@code libraries} array of a loader profile document.
 *
 * <p>Fabric and Quilt both publish profiles whose libraries are plain
 * {@code {"name": "group:artifact:version", "url": "https://repo/", "sha1": ...}}
 * objects — no {@code downloads} block, unlike Mojang's version JSONs. The
 * top-level {@code url} is a Maven <em>repository root</em>, so the file path has
 * to be derived from the coordinate. That derivation is the whole reason this
 * class exists: getting it wrong produces a valid-looking plan that 404s on every
 * library at install time.
 *
 * <p>Hashes are used when present and left unknown otherwise. Fabric publishes
 * them for most entries; Quilt publishes none at all, and neither mirror serves
 * {@code .sha1} sidecars, so those files are installed unverified rather than
 * being silently reported as checked.
 */
public final class ProfileLibraries {

    private ProfileLibraries() {
    }

    /**
     * The converted libraries.
     *
     * @param files one file per library, in document order
     * @param warnings entries that had to be skipped or completed lossily
     */
    public record Result(List<ManagedFile> files, List<Note> warnings) {
        public Result {
            files = List.copyOf(files);
            warnings = List.copyOf(warnings);
        }
    }

    /**
     * Converts a profile's {@code libraries} array.
     *
     * @param librariesNode the array node, may be {@code null}
     * @param what label used in warning messages
     */
    public static Result read(JsonNode librariesNode, String what) {
        List<ManagedFile> files = new ArrayList<>();
        List<Note> warnings = new ArrayList<>();
        if (librariesNode == null || librariesNode.isNull()) {
            return new Result(files, warnings);
        }
        if (!librariesNode.isArray()) {
            warnings.add(Note.of("err.profile.librariesNotArray", what));
            return new Result(files, warnings);
        }
        List<String> seen = new ArrayList<>();
        int index = 0;
        for (JsonNode entry : librariesNode) {
            index++;
            if (!entry.isObject()) {
                warnings.add(Note.of("err.profile.libraryNotObject", index, what));
                continue;
            }
            JsonNode nameNode = entry.get("name");
            if (nameNode == null || !nameNode.isTextual() || nameNode.asText().isBlank()) {
                warnings.add(Note.of("err.profile.libraryNoName", index, what));
                continue;
            }
            String name = nameNode.asText();
            MavenCoordinates.Coordinate coordinate;
            try {
                coordinate = MavenCoordinates.parse(name);
            } catch (IllegalArgumentException e) {
                warnings.add(Note.of("err.profile.coordinateInvalid", what, name));
                continue;
            }
            if (isNativeClassifier(coordinate)) {
                // Profile documents describe the launcher classpath only. A natives
                // entry would need unpacking into <version>-natives, which no
                // launcher reads from a loader profile.
                continue;
            }
            JsonNode urlNode = entry.get("url");
            String mavenBase = urlNode != null && urlNode.isTextual() ? urlNode.asText().trim() : "";
            if (mavenBase.isBlank()) {
                warnings.add(Note.of("err.profile.libraryNoRepository", name, what));
                continue;
            }
            String key = coordinate.mavenPath().toLowerCase(java.util.Locale.ROOT);
            if (seen.contains(key)) {
                continue;
            }
            seen.add(key);

            String sha1 = io.github.mcxz.app.metadata.MetadataMapper.normalizeHex(
                    io.github.mcxz.app.metadata.MetadataMapper.optionalText(entry, "sha1", ""));
            String sha256 = io.github.mcxz.app.metadata.MetadataMapper.normalizeHex(
                    io.github.mcxz.app.metadata.MetadataMapper.optionalText(entry, "sha256", ""));
            long size = io.github.mcxz.app.metadata.MetadataMapper.optionalLong(entry, "size", -1L);
            // Both hashes are kept when published: SHA-1 is what the launcher
            // ecosystem checks, SHA-256 is what we check when it is available.
            FileIntegrity integrity = sha1.isBlank() && sha256.isBlank()
                    ? FileIntegrity.UNKNOWN
                    : new FileIntegrity(size, sha1, sha256);
            files.add(LoaderSupport.libraryFile(coordinate, mavenBase, integrity));
        }
        return new Result(files, warnings);
    }

    /**
     * Whether a coordinate names a native binary rather than a launcher jar.
     *
     * <p>Classifiers such as {@code natives-windows} appear in vanilla metadata;
     * loader profiles sometimes echo them. Installing them under
     * {@code libraries/} is harmless but pointless, and unpacking them is the
     * launcher's job, not the installer's.
     */
    private static boolean isNativeClassifier(MavenCoordinates.Coordinate coordinate) {
        return coordinate.classifier().toLowerCase(java.util.Locale.ROOT).startsWith("natives");
    }
}
