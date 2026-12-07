package io.github.mcxz.app.filesystem;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Enumeration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Extracts selected prefix trees (such as {@code overrides/} and
 * {@code client-overrides/}) from a modpack ZIP archive safely.
 *
 * <p>Guards against Zip-Slip path traversal, absolute/drive-qualified entries,
 * excessive entry counts, and Zip-Bomb decompression explosions.
 */
public final class SafeZipExtractor {

    /** Hard cap on extracted entries per archive to reject Zip-Bombs. */
    public static final int DEFAULT_MAX_ENTRIES = 20_000;

    /** Hard cap on total uncompressed bytes per archive (2 GiB). */
    public static final long DEFAULT_MAX_TOTAL_BYTES = 2L * 1024 * 1024 * 1024;

    /** Hard cap on a single extracted entry (512 MiB). */
    public static final long DEFAULT_MAX_ENTRY_BYTES = 512L * 1024 * 1024;

    private final int maxEntries;
    private final long maxTotalBytes;
    private final long maxEntryBytes;

    public SafeZipExtractor() {
        this(DEFAULT_MAX_ENTRIES, DEFAULT_MAX_TOTAL_BYTES, DEFAULT_MAX_ENTRY_BYTES);
    }

    public SafeZipExtractor(int maxEntries, long maxTotalBytes, long maxEntryBytes) {
        if (maxEntries <= 0 || maxTotalBytes <= 0 || maxEntryBytes <= 0) {
            throw new IllegalArgumentException("extraction limits must be positive");
        }
        this.maxEntries = maxEntries;
        this.maxTotalBytes = maxTotalBytes;
        this.maxEntryBytes = maxEntryBytes;
    }

    public record ExtractionSummary(int filesExtracted, long bytesExtracted, boolean cancelled) {
    }

    /**
     * Extracts entries matching each prefix in {@code prefixes} (in order, so later
     * prefixes such as {@code client-overrides/} cleanly override earlier ones).
     */
    public ExtractionSummary extractPrefixes(
            Path archivePath,
            Path targetRoot,
            List<String> prefixes,
            AtomicBoolean cancelled,
            Consumer<String> onFile) throws IOException {
        Objects.requireNonNull(archivePath, "archivePath");
        Objects.requireNonNull(targetRoot, "targetRoot");
        Objects.requireNonNull(prefixes, "prefixes");

        Path normalizedRoot = targetRoot.toAbsolutePath().normalize();
        Files.createDirectories(normalizedRoot);

        int extractedFiles = 0;
        long totalBytes = 0L;
        byte[] buffer = new byte[64 * 1024];

        try (ZipFile zip = new ZipFile(archivePath.toFile())) {
            for (String rawPrefix : prefixes) {
                if (rawPrefix == null || rawPrefix.isBlank()) {
                    continue;
                }
                String prefix = normalizePrefix(rawPrefix);
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    if (cancelled != null && cancelled.get()) {
                        return new ExtractionSummary(extractedFiles, totalBytes, true);
                    }
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName().replace('\\', '/');
                    if (!name.startsWith(prefix)) {
                        continue;
                    }
                    String relative = name.substring(prefix.length());
                    if (relative.isEmpty() || entry.isDirectory()) {
                        continue;
                    }
                    Path destination = resolveSafeTarget(normalizedRoot, relative);
                    extractedFiles++;
                    if (extractedFiles > maxEntries) {
                        throw new IOException("archive exceeds maximum allowed entry count (" + maxEntries + ")");
                    }

                    Path parent = destination.getParent();
                    if (parent != null) {
                        Files.createDirectories(parent);
                    }
                    if (onFile != null) {
                        onFile.accept(relative);
                    }

                    long entryBytes = 0L;
                    boolean completedEntry = false;
                    try {
                        try (InputStream in = zip.getInputStream(entry);
                                OutputStream out = Files.newOutputStream(
                                        destination,
                                        StandardOpenOption.CREATE,
                                        StandardOpenOption.WRITE,
                                        StandardOpenOption.TRUNCATE_EXISTING)) {
                            int read;
                            while ((read = in.read(buffer)) >= 0) {
                                if (cancelled != null && cancelled.get()) {
                                    return new ExtractionSummary(extractedFiles - 1, totalBytes, true);
                                }
                                entryBytes += read;
                                totalBytes += read;
                                if (entryBytes > maxEntryBytes) {
                                    throw new IOException("archive entry exceeds size limit: " + relative);
                                }
                                if (totalBytes > maxTotalBytes) {
                                    throw new IOException("archive exceeds total uncompressed size limit");
                                }
                                out.write(buffer, 0, read);
                            }
                            completedEntry = true;
                        }
                    } finally {
                        if (!completedEntry) {
                            Files.deleteIfExists(destination);
                        }
                    }
                }
            }
        }
        return new ExtractionSummary(extractedFiles, totalBytes, false);
    }

    /** Validates and resolves a zip-relative path strictly inside {@code normalizedRoot}. */
    static Path resolveSafeTarget(Path normalizedRoot, String relative) throws IOException {
        String cleaned = relative.replace('\\', '/');
        if (cleaned.startsWith("/") || cleaned.matches("^[A-Za-z]:.*")) {
            throw new IOException("absolute path in archive rejected: " + relative);
        }
        for (String segment : cleaned.split("/")) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                throw new IOException("path traversal in archive rejected: " + relative);
            }
        }
        Path resolved = normalizedRoot.resolve(cleaned.replace('/', java.io.File.separatorChar)).normalize();
        if (!resolved.startsWith(normalizedRoot) || resolved.equals(normalizedRoot)) {
            throw new IOException("archive entry escapes target directory: " + relative);
        }
        return resolved;
    }

    private static String normalizePrefix(String raw) {
        String s = raw.replace('\\', '/').trim();
        while (s.startsWith("/")) {
            s = s.substring(1);
        }
        if (!s.endsWith("/")) {
            s = s + "/";
        }
        return s;
    }
}
