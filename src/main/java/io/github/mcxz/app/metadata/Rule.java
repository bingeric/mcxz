package io.github.mcxz.app.metadata;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A {@code rules} entry from a library or argument list.
 *
 * <p>Minecraft decides whether a library applies by evaluating these rules for
 * the current platform and enabled features. Getting this wrong manifests as
 * "works on my machine, missing native on another", so the evaluation lives in
 * one tested place instead of being inlined per caller.
 *
 * @param action {@code "allow"} or {@code "disallow"}
 * @param os the OS constraint, or empty
 * @param features feature toggles that must all match
 */
public record Rule(String action, OsConstraint os, List<FeatureConstraint> features) {

    public Rule {
        Objects.requireNonNull(action, "action");
        features = features == null ? List.of() : List.copyOf(features);
        if (!action.equals("allow") && !action.equals("disallow")) {
            throw new IllegalArgumentException("rule action must be allow/disallow: " + action);
        }
    }

    /**
     * The OS constraint of a rule.
     *
     * @param name {@code windows}/{@code osx}/{@code linux}, or null for any
     * @param arch the required arch, or null for any
     * @param version a regex the OS version must match, or null for any
     */
    public record OsConstraint(String name, String arch, String version) {
        public boolean matches(Platform platform) {
            if (name != null && !name.equalsIgnoreCase(platform.osName())) {
                return false;
            }
            if (arch != null && !platform.matchesArch(arch)) {
                return false;
            }
            if (version != null && !platform.osVersion().matches(version)) {
                return false;
            }
            return true;
        }
    }

    /** A {@code features} entry: a named toggle that must equal {@code value}. */
    public record FeatureConstraint(String name, boolean value) {
        public boolean matches(FeatureSet features) {
            return features.isEnabled(name) == value;
        }
    }

    /**
     * Evaluates a rule list against a platform.
     *
     * <p>The vanilla algorithm: start from the list's default, then walk the rules
     * in order; every rule whose OS/features match overwrites the decision with
     * its action. If no rule matches, the default stands.
     *
     * @param rules the rules, possibly empty
     * @param defaultValue whether to apply when no rule matches
     */
    public static boolean evaluate(
            List<Rule> rules, boolean defaultValue, Platform platform, FeatureSet features) {
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(features, "features");
        if (rules == null || rules.isEmpty()) {
            return defaultValue;
        }
        boolean result = defaultValue;
        for (Rule rule : rules) {
            if (rule.matches(platform, features)) {
                result = rule.action().equals("allow");
            }
        }
        return result;
    }

    private boolean matches(Platform platform, FeatureSet activeFeatures) {
        if (os != null && !os.matches(platform)) {
            return false;
        }
        for (FeatureConstraint required : features) {
            if (!required.matches(activeFeatures)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The platform the installer is targeting.
     *
     * <p>Deliberately not {@code System.getProperty} calls scattered through the
     * code: tests must be able to ask "would this install a native for linux-arm64
     * while running on Windows?".
     */
    public record Platform(String osName, String osArch, String osVersion) {

        public Platform {
            Objects.requireNonNull(osName, "osName");
            Objects.requireNonNull(osArch, "osArch");
            osVersion = osVersion == null ? "" : osVersion;
        }

        /** The platform this process is running on. */
        public static Platform current() {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
            String version = System.getProperty("os.version", "");
            String name;
            if (os.contains("win")) {
                name = "windows";
            } else if (os.contains("mac") || os.contains("darwin")) {
                name = "osx";
            } else {
                name = "linux";
            }
            return new Platform(name, arch, version);
        }

        /**
         * Whether an arch constraint matches.
         *
         * <p>Mojang writes {@code x86} for 32-bit Intel and {@code arm64} for
         * aarch64; the JVM reports {@code x86}/{@code amd64}/{@code aarch64}
         * depending on vendor, so both spellings are accepted.
         */
        public boolean matchesArch(String required) {
            String r = required.toLowerCase(Locale.ROOT);
            String a = osArch.toLowerCase(Locale.ROOT);
            return switch (r) {
                case "x86", "i386", "i686" -> a.equals("x86") || a.equals("i386") || a.equals("i686");
                case "x86_64", "amd64" -> a.equals("amd64") || a.equals("x86_64");
                case "arm64", "aarch64" -> a.equals("aarch64") || a.equals("arm64");
                case "arm32", "arm" -> a.equals("arm");
                default -> a.equals(r);
            };
        }

        /** The classifier suffix used by JavaFX and LWJGL natives. */
        public String nativeClassifier() {
            boolean arm = osArch.contains("aarch64") || osArch.contains("arm64");
            return switch (osName) {
                case "windows" -> arm ? "windows-arm64" : "windows";
                case "osx" -> arm ? "macos-arm64" : "macos";
                default -> arm ? "linux-arm64" : "linux";
            };
        }
    }

    /** The {@code features} set from the launcher. The installer enables none. */
    public record FeatureSet(java.util.Map<String, Boolean> enabled) {

        private static final FeatureSet EMPTY = new FeatureSet(java.util.Map.of());

        public static FeatureSet none() {
            return EMPTY;
        }

        public static FeatureSet of(String... names) {
            java.util.Map<String, Boolean> map = new java.util.HashMap<>();
            for (String name : names) {
                map.put(name, true);
            }
            return new FeatureSet(map);
        }

        public boolean isEnabled(String name) {
            // The vanilla default for an unspecified feature is false, which is
            // why a rule mentioning "has_custom_resolution" does not apply here.
            return enabled.getOrDefault(name, false);
        }
    }
}
