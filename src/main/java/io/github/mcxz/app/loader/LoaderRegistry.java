package io.github.mcxz.app.loader;

import io.github.mcxz.app.domain.LoaderId;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The catalogue of installed loaders.
 *
 * <p>Registration happens once, at start-up, and lookups are then lock-free, so
 * the UI can ask "which providers exist" on the JavaFX thread without touching
 * anything that blocks.
 *
 * <p>The registry deliberately does not construct providers: it receives ready
 * instances. That keeps the wiring decisions (which HTTP client, which metadata
 * source) in the application layer where the rest of the configuration lives.
 */
public final class LoaderRegistry {

    private final Map<LoaderId, LoaderProvider> providers = new EnumMap<>(LoaderId.class);

    /**
     * Registers a provider.
     *
     * @throws IllegalStateException if the loader already has one, which would
     *     make the choice of provider depend on start-up order
     */
    public void register(LoaderProvider provider) {
        LoaderId id = provider.loaderId();
        LoaderProvider previous = providers.put(id, provider);
        if (previous != null) {
            providers.put(id, previous);
            throw new IllegalStateException("duplicate loader provider for " + id);
        }
    }

    /**
     * The provider for a loader.
     *
     * @throws IllegalStateException when the loader is advertised in the UI but
     *     was never wired up; failing loudly here beats a silent "unsupported"
     *     message that sends the user looking for a missing feature
     */
    public LoaderProvider require(LoaderId id) {
        LoaderProvider provider = providers.get(id);
        if (provider == null) {
            throw new IllegalStateException("no provider registered for " + id);
        }
        return provider;
    }

    public Optional<LoaderProvider> find(LoaderId id) {
        return Optional.ofNullable(providers.get(id));
    }

    /** Every registered loader, in enum order so the UI list is stable. */
    public List<LoaderProvider> all() {
        return List.copyOf(providers.values());
    }

    /** Registered loaders in declaration order. */
    public List<LoaderId> loaders() {
        return List.copyOf(providers.keySet());
    }

    public boolean isEmpty() {
        return providers.isEmpty();
    }
}
