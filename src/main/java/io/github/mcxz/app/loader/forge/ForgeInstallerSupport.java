package io.github.mcxz.app.loader.forge;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.InstallPlan;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.domain.Note;
import io.github.mcxz.app.i18n.Messages;
import io.github.mcxz.app.loader.BinaryFetcher;
import io.github.mcxz.app.loader.LoaderMetaSource;
import io.github.mcxz.app.loader.LoaderProvider;
import io.github.mcxz.app.loader.LoaderSupport;
import io.github.mcxz.app.loader.MetadataFetcher;
import io.github.mcxz.app.metadata.Library;
import io.github.mcxz.app.metadata.MavenCoordinates;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Shared installer-jar verification and plan-building helpers for Forge and
 * NeoForge, which share the same {@code install_profile.json} recipe format.
 */
public final class ForgeInstallerSupport {

    private ForgeInstallerSupport() {
    }

    public static LoaderProvider.LoaderAddition prepareFromInstaller(
            String loaderDisplayName,
            String mc,
            String versionId,
            MavenCoordinates.Coordinate installer,
            String defaultMavenRoot,
            boolean supportsSkipIfExists,
            MetadataFetcher metadata,
            LoaderMetaSource mavenMeta,
            BinaryFetcher binaries)
            throws IOException {

        String installerPath = "libraries/" + installer.mavenPath();
        URI installerUri = URI.create(MavenCoordinates.artifactUrl(defaultMavenRoot, installer));

        List<URI> candidates = candidates(mavenMeta, installerUri, installer.mavenPath());
        byte[] jar = binaries.fetchFirst(candidates);
        if (jar.length == 0) {
            throw new MetadataFetcher.MetadataIOException(
                    "empty installer jar for " + installerPath,
                    new AppError(ErrorType.METADATA_INVALID, "err.installer.empty", installerUri.toString()));
        }
        String published = publishedSha1(metadata, candidates);
        String actual = sha1(jar);
        if (!actual.equals(published)) {
            throw new MetadataFetcher.MetadataIOException(
                    "installer sha1 mismatch: expected " + published + " but was " + actual,
                    new AppError(ErrorType.CHECKSUM_MISMATCH,
                            "err.installer.checksumFailed",
                            installerUri + " (expected " + published + ", actual " + actual + ")"));
        }

        InstallerProfile profile;
        try {
            profile = InstallerProfileReader.read(jar);
        } catch (IOException e) {
            throw new MetadataFetcher.MetadataIOException(
                    "installer jar metadata unreadable: " + e.getMessage(),
                    new AppError(ErrorType.METADATA_INVALID, "err.installer.unreadable", e.getMessage(), e));
        }
        if (!profile.minecraftVersion().equalsIgnoreCase(mc)) {
            throw new IOException(Messages.english("err.installer.mcMismatch", profile.minecraftVersion(), mc));
        }

        List<ManagedFile> files = new ArrayList<>();
        files.add(ManagedFile.downloadable(installerPath, jar.length, actual, installerUri));

        List<Library> versionLibraries = ForgeLoaderProvider.parseVersionLibraries(profile);
        files.addAll(LoaderSupport.preferVerified(
                ForgeLoaderProvider.libraryFiles(profile.libraries(), defaultMavenRoot),
                ForgeLoaderProvider.versionLibraryFiles(versionLibraries)));

        InstallerProfile actualProfile = ForgeLoaderProvider.withLibraries(profile, versionLibraries);
        List<InstallPlan.InstallStep> steps = new ArrayList<>();
        steps.add(new InstallPlan.WriteTextStep(
                "versions/" + versionId + "/" + versionId + ".json",
                ForgeLoaderProvider.normalizedProfile(profile.versionJson(), versionId),
                Note.of("step.writeLoaderJson", loaderDisplayName)));
        steps.addAll(ForgeLoaderProvider.processorSteps(
                actualProfile, mc, installerPath, supportsSkipIfExists));

        return new LoaderProvider.LoaderAddition(
                files, steps, ForgeLoaderProvider.requiredJavaMajor(profile.versionJson(), mc));
    }

    static List<URI> candidates(LoaderMetaSource mavenMeta, URI vendorUri, String repositoryPath) {
        List<URI> candidates = new ArrayList<>(mavenMeta.endpoints(repositoryPath));
        if (!candidates.contains(vendorUri)) {
            candidates.add(vendorUri);
        }
        return List.copyOf(candidates);
    }

    static String publishedSha1(MetadataFetcher metadata, List<URI> candidates) throws IOException {
        if (candidates.isEmpty()) {
            throw new MetadataFetcher.MetadataIOException(
                    "no candidate for installer sha1 sidecar",
                    new AppError(ErrorType.NOT_FOUND, "err.installer.noSidecar", "", null));
        }
        List<URI> sidecarCandidates = candidates.stream()
                .map(LoaderSupport::sidecarSha1Url)
                .toList();
        URI first = sidecarCandidates.get(0);
        String published;
        try {
            published = LoaderSupport.parseSidecarSha1(fetchFirstText(metadata, sidecarCandidates));
        } catch (IOException e) {
            throw new MetadataFetcher.MetadataIOException(
                    "installer sha1 sidecar unavailable: " + first,
                    new AppError(ErrorType.METADATA_INVALID,
                            "err.installer.unverifiable", first.toString(), e));
        }
        if (published.isEmpty()) {
            throw new MetadataFetcher.MetadataIOException(
                    "installer sha1 sidecar empty: " + first,
                    new AppError(ErrorType.METADATA_INVALID, "err.installer.unverifiable", first.toString()));
        }
        return published;
    }

    private static String fetchFirstText(MetadataFetcher metadata, List<URI> candidates) throws IOException {
        IOException last = null;
        for (URI candidate : candidates) {
            try {
                return metadata.fetch(candidate);
            } catch (IOException e) {
                last = e;
            }
        }
        throw last == null
                ? new MetadataFetcher.MetadataIOException("no sidecar candidate answered",
                        new AppError(ErrorType.NOT_FOUND, "err.installer.noSidecar", "", null))
                : last;
    }

    static String sha1(byte[] body) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(body);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                hex.append(String.format(Locale.ROOT, "%02x", value));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 is required by the JVM specification", e);
        }
    }

    static String sha1Of(String text) {
        return sha1(text.getBytes(StandardCharsets.UTF_8));
    }

    public static String requireText(String value, String what) throws IOException {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty()) {
            throw new MetadataFetcher.MetadataIOException(
                    "blank " + what,
                    new AppError(ErrorType.INCOMPATIBLE_VERSION, "err.loader.versionRequired", what));
        }
        return trimmed;
    }
}
