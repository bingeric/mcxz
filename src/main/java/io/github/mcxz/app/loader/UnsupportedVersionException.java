package io.github.mcxz.app.loader;

/**
 * Thrown when a loader has no build for a requested Minecraft version.
 *
 * <p>This is a user-correctable condition, not a bug: the UI turns it into
 * {@link io.github.mcxz.app.domain.ErrorType#INCOMPATIBLE_VERSION} and asks the
 * user to pick another version pair.
 */
public class UnsupportedVersionException extends Exception {

    private final String loaderId;
    private final String minecraftVersion;
    private final String loaderVersion;

    public UnsupportedVersionException(
            String loaderId, String minecraftVersion, String loaderVersion, String message) {
        super(message);
        this.loaderId = loaderId;
        this.minecraftVersion = minecraftVersion;
        this.loaderVersion = loaderVersion == null ? "" : loaderVersion;
    }

    public String loaderId() {
        return loaderId;
    }

    public String minecraftVersion() {
        return minecraftVersion;
    }

    public String loaderVersion() {
        return loaderVersion;
    }
}
