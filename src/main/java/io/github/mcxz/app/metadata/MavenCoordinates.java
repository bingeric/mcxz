package io.github.mcxz.app.metadata;

import java.util.Locale;

/**
 * Parsing and rendering of Maven coordinates as they appear in Minecraft metadata.
 *
 * <p>Lives in {@code app.metadata} because the format is defined by the metadata
 * documents, not by any one loader: Mojang's version JSONs, Fabric's profiles,
 * Quilt's launcher metadata and both installer JSONs all use it.
 */
public final class MavenCoordinates {

    private MavenCoordinates() {
    }

    /**
     * A parsed Maven coordinate.
     *
     * @param groupId the group, e.g. {@code net.fabricmc}
     * @param artifactId the artifact, e.g. {@code fabric-loader}
     * @param version the version
     * @param classifier the classifier, or empty
     * @param extension the file extension, {@code jar} unless stated
     */
    public record Coordinate(
            String groupId,
            String artifactId,
            String version,
            String classifier,
            String extension) {

        /**
         * Normalises the optional parts so callers never have to null-check them.
         *
         * <p>{@link #parse} always fills them in, but code that builds a coordinate by
         * hand naturally writes {@code null} for "no classifier" — and a null classifier
         * used to reach {@link #mavenPath()} and throw a {@link NullPointerException}
         * while building a download URL.
         */
        public Coordinate {
            if (groupId == null || groupId.isBlank()) {
                throw new IllegalArgumentException("empty Maven group id");
            }
            if (artifactId == null || artifactId.isBlank()) {
                throw new IllegalArgumentException("empty Maven artifact id");
            }
            if (version == null || version.isBlank()) {
                throw new IllegalArgumentException("empty Maven version");
            }
            classifier = classifier == null ? "" : classifier;
            extension = extension == null || extension.isBlank() ? "jar" : extension;
        }

        /** The path under a Maven root, also the path under {@code libraries/}. */
        public String mavenPath() {
            StringBuilder name = new StringBuilder(artifactId).append('-').append(version);
            if (!classifier.isBlank()) {
                name.append('-').append(classifier);
            }
            name.append('.').append(extension);
            return groupId.replace('.', '/') + '/' + artifactId + '/' + version + '/' + name;
        }

        /** The file name portion of {@link #mavenPath()}. */
        public String fileName() {
            String path = mavenPath();
            int slash = path.lastIndexOf('/');
            return slash < 0 ? path : path.substring(slash + 1);
        }
    }

    /**
     * Parses {@code group:artifact:version[:classifier][@extension]}.
     *
     * @throws IllegalArgumentException when the string is not a valid coordinate,
     *     which indicates broken metadata rather than a user error
     */
    public static Coordinate parse(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("empty Maven coordinate");
        }
        String extension = "jar";
        String coordinate = name.trim();
        int at = coordinate.indexOf('@');
        if (at >= 0) {
            extension = coordinate.substring(at + 1);
            coordinate = coordinate.substring(0, at);
            if (extension.isBlank()) {
                throw new IllegalArgumentException("empty extension in '" + name + "'");
            }
        }
        String[] parts = coordinate.split(":");
        if (parts.length < 3 || parts.length > 4) {
            throw new IllegalArgumentException("unexpected Maven coordinate: '" + name + "'");
        }
        for (String part : parts) {
            if (part.isBlank()) {
                throw new IllegalArgumentException(
                        "blank segment in Maven coordinate: '" + name + "'");
            }
        }
        String classifier = parts.length == 4 ? parts[3] : "";
        return new Coordinate(parts[0], parts[1], parts[2], classifier, extension);
    }

    /**
     * Builds the absolute URL of an artifact served from {@code mavenBase}.
     *
     * @param mavenBase repository root such as {@code https://maven.fabricmc.net/}
     * @param coordinate the artifact coordinate
     */
    public static String artifactUrl(String mavenBase, Coordinate coordinate) {
        String base = mavenBase.endsWith("/") ? mavenBase : mavenBase + "/";
        return base + coordinate.mavenPath();
    }

    /** Renders a coordinate, dropping empty parts. */
    public static String render(Coordinate coordinate) {
        StringBuilder text = new StringBuilder()
                .append(coordinate.groupId()).append(':')
                .append(coordinate.artifactId()).append(':')
                .append(coordinate.version());
        if (!coordinate.classifier().isBlank()) {
            text.append(':').append(coordinate.classifier());
        }
        if (!"jar".equals(coordinate.extension())) {
            text.append('@').append(coordinate.extension());
        }
        return text.toString();
    }

    /** Lower-cased extension without the leading dot, for comparisons. */
    static String normalizeExtension(String extension) {
        if (extension == null || extension.isBlank()) {
            return "jar";
        }
        String trimmed = extension.trim().toLowerCase(Locale.ROOT);
        return trimmed.startsWith(".") ? trimmed.substring(1) : trimmed;
    }
}
