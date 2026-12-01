package io.github.mcxz.app.download;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.DownloadSource;
import io.github.mcxz.app.domain.DownloadTask;
import io.github.mcxz.app.domain.ErrorType;
import io.github.mcxz.app.domain.FileIntegrity;
import io.github.mcxz.app.domain.ManagedFile;
import io.github.mcxz.app.domain.ResourceKind;
import io.github.mcxz.app.domain.TaskState;
import io.github.mcxz.app.filesystem.GameDirectory;
import io.github.mcxz.app.filesystem.StagingArea;
import io.github.mcxz.app.logging.AppLogger;
import io.github.mcxz.app.source.DefaultSourceResolver;
import io.github.mcxz.app.source.SourceResolver;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link DownloadEngine}, using the {@link DownloadEngine.HttpClientFacade}
 * test seam so nothing ever opens a socket.
 *
 * <p>{@code DownloadEngine} is the only place that decides "this file is done", so
 * every test here pins down one way that decision can go wrong: trusting an
 * existing file whose hash does not match, treating "no hash published" as
 * "verified", aborting a whole batch because one optional library 404s, burning
 * three retries on a deterministic failure, or silently dropping a file out of the
 * result so the batch looks successful while an artifact is missing.
 */
class DownloadEngineTest {

    /** SHA-1 of {@code "abc"}. Fixed vectors keep the expectations checkable by eye. */
    private static final String ABC_SHA1 = "a9993e364706816aba3e25717850c26c9cd0d89d";

    private static final String ABC = "abc";

    private static final URI OFFICIAL_URL =
            URI.create("https://resources.download.minecraft.net/ab/abcdef");

    @TempDir
    Path gameRoot;

    private GameDirectory game;

    private StagingArea staging;

    @BeforeEach
    void setUp() throws IOException {
        game = GameDirectory.open(gameRoot);
        staging = StagingArea.create(gameRoot);
    }

    // ------------------------------------------------------------------
    // Happy path and the existing-file shortcuts.
    // ------------------------------------------------------------------

    @Test
    @DisplayName("a batch in which every file downloads reports ok and sums the transferred bytes")
    void allFilesSucceed() throws IOException {
        FakeFacade facade = new FakeFacade(writeAndSucceed(ABC));
        List<ManagedFile> files = List.of(
                sha1File("libraries/com/example/a.jar"),
                sha1File("libraries/com/example/b.jar"),
                sha1File("versions/1.21.4/1.21.4.json"));

        DownloadEngine.BatchResult result = engine(facade)
                .downloadAll(files, game, staging, null, new AtomicBoolean());

        assertAll(
                () -> assertTrue(result.ok(), "a batch with no failures must report ok()"),
                () -> assertEquals(3, result.completed().size(),
                        "every file must be reported as completed"),
                () -> assertTrue(result.skipped().isEmpty(), "nothing pre-existed, nothing to skip"),
                () -> assertTrue(result.failures().isEmpty(), "no file should have failed"),
                () -> assertEquals(9L, result.totalBytes(),
                        "three 3-byte bodies must add up to 9 bytes"),
                () -> assertEquals(3, result.totalFiles(),
                        "totalFiles must account for every planned file"),
                () -> assertEquals(ABC, Files.readString(game.resolve("libraries/com/example/a.jar")),
                        "the committed file must contain exactly the downloaded body"));
    }

    @Test
    @DisplayName("an existing file whose SHA-1 matches is skipped without touching the network")
    void existingVerifiedFileIsSkipped() throws IOException {
        Path target = game.resolve("libraries/com/example/a.jar");
        Files.createDirectories(target.getParent());
        Files.writeString(target, ABC, StandardCharsets.UTF_8);
        FakeFacade facade = new FakeFacade(writeAndSucceed("should never be written"));

        DownloadEngine.BatchResult result = engine(facade)
                .downloadAll(List.of(sha1File("libraries/com/example/a.jar")),
                        game, staging, null, new AtomicBoolean());

        assertAll(
                () -> assertTrue(result.ok(), "re-running an install must not fail"),
                () -> assertEquals(1, result.skipped().size(),
                        "a hash-matching file must be counted as skipped"),
                () -> assertTrue(result.completed().isEmpty(),
                        "a skipped file must not also count as completed"),
                () -> assertEquals(0, result.totalBytes(),
                        "nothing was transferred, so no bytes may be reported"),
                () -> assertEquals(0, facade.fetchCalls(),
                        "a verified file must never be fetched again"),
                () -> assertEquals(0, facade.statusCalls(),
                        "no HTTP call of any kind is needed for a verified file"),
                () -> assertEquals(ABC, Files.readString(target, StandardCharsets.UTF_8),
                        "the existing file must be left untouched"));
    }

    @Test
    @DisplayName("an existing but hash-mismatched file is downloaded again, not trusted")
    void existingFileWithWrongHashIsRedownloaded() throws IOException {
        // Same length as the expected body, different content: only the hash check
        // can tell these apart, which is exactly the bug this test guards.
        Path target = game.resolve("libraries/com/example/a.jar");
        Files.createDirectories(target.getParent());
        Files.writeString(target, "abd", StandardCharsets.UTF_8);
        FakeFacade facade = new FakeFacade(writeAndSucceed(ABC));

        DownloadEngine.BatchResult result = engine(facade)
                .downloadAll(List.of(sha1File("libraries/com/example/a.jar")),
                        game, staging, null, new AtomicBoolean());

        assertAll(
                () -> assertEquals(1, facade.fetchCalls(),
                        "a stale file with the wrong sha1 must be downloaded again"),
                () -> assertEquals(1, result.completed().size(),
                        "the re-downloaded file must be reported as completed"),
                () -> assertTrue(result.skipped().isEmpty(),
                        "a mismatched file must never be reported as skipped"),
                () -> assertEquals(ABC, Files.readString(target, StandardCharsets.UTF_8),
                        "the stale content must be replaced by the verified body"));
    }

    @Test
    @DisplayName("an existing file with no published hash is not treated as verified")
    void existingFileWithUnknownIntegrityIsRedownloaded() throws IOException {
        Path target = game.resolve("libraries/com/example/unknown.jar");
        Files.createDirectories(target.getParent());
        Files.writeString(target, "pre-existing content", StandardCharsets.UTF_8);
        FakeFacade facade = new FakeFacade(writeAndSucceed(ABC));
        ManagedFile file = new ManagedFile(
                "libraries/com/example/unknown.jar", FileIntegrity.UNKNOWN, OFFICIAL_URL, false);

        DownloadEngine.BatchResult result = engine(facade)
                .downloadAll(List.of(file), game, staging, null, new AtomicBoolean());

        assertAll(
                () -> assertEquals(1, facade.fetchCalls(),
                        "without a hash there is nothing to verify, so the file must be fetched"),
                () -> assertTrue(result.skipped().isEmpty(),
                        "an unverifiable existing file must not be reported as skipped"),
                () -> assertEquals(1, result.completed().size(),
                        "the newly downloaded file must be reported as completed"),
                () -> assertEquals(ABC, Files.readString(target, StandardCharsets.UTF_8),
                        "the newly downloaded body must win over the unverifiable old file"));
    }

    // ------------------------------------------------------------------
    // Failure isolation, retries and candidate ordering.
    // ------------------------------------------------------------------

    @Test
    @DisplayName("one failed file does not abort the batch and is the only entry in failures")
    void oneFailureDoesNotAbortTheBatch() throws IOException {
        FakeFacade facade = new FakeFacade((url, attempt, tempFile) -> {
            if (url.getPath().endsWith("bad.jar")) {
                return FileDownloader.Outcome.failed(
                        new AppError(ErrorType.NOT_FOUND, "该文件不存在"));
            }
            return writeAndSucceed(ABC).fetch(url, attempt, tempFile);
        });
        List<ManagedFile> files = List.of(
                file("libraries/ok1.jar", URI.create("https://example.invalid/ok1.jar")),
                file("libraries/bad.jar", URI.create("https://example.invalid/bad.jar")),
                file("libraries/ok2.jar", URI.create("https://example.invalid/ok2.jar")));

        DownloadEngine.BatchResult result = engine(facade)
                .downloadAll(files, game, staging, null, new AtomicBoolean());

        assertAll(
                () -> assertFalse(result.ok(), "a batch with a failure must not report ok()"),
                () -> assertEquals(2, result.completed().size(),
                        "the two healthy files must still complete"),
                () -> assertEquals(Set.of("libraries/bad.jar"), result.failures().keySet(),
                        "only the failing file may appear in failures"),
                () -> assertEquals(ErrorType.NOT_FOUND,
                        result.failures().get("libraries/bad.jar").type(),
                        "the original error type must be preserved"),
                () -> assertEquals(3, result.totalFiles(),
                        "a failed file must still be counted, not dropped"));
    }

    @Test
    @DisplayName("a retryable failure is retried and the file still ends up completed")
    void retryableFailureIsRetriedAndSucceeds() {
        FakeFacade facade = new FakeFacade((url, attempt, tempFile) -> attempt == 1
                ? FileDownloader.Outcome.failed(new AppError(ErrorType.TIMEOUT, "下载超时"))
                : writeAndSucceed(ABC).fetch(url, attempt, tempFile));

        DownloadEngine.BatchResult result = engine(facade)
                .downloadAll(List.of(sha1File("libraries/com/example/a.jar")),
                        game, staging, null, new AtomicBoolean());

        assertAll(
                () -> assertTrue(result.ok(), "a retry that succeeds must not leave a failure"),
                () -> assertEquals(1, result.completed().size(),
                        "the file must be reported as completed after the retry"),
                () -> assertEquals(2, facade.fetchCalls(),
                        "a TIMEOUT must be attempted again, so the facade sees two calls"),
                () -> assertTrue(result.failures().isEmpty(),
                        "an eventually successful download must not be listed as failed"));
    }

    @Test
    @DisplayName("a deterministic failure moves to the next candidate instead of being retried")
    void deterministicFailureMovesToNextCandidateWithoutRetrying() {
        StubResolver resolver = new StubResolver(true,
                mirror("m1", 1), mirror("m2", 2), mirror("m3", 3));
        FakeFacade facade = new FakeFacade((url, attempt, tempFile) ->
                FileDownloader.Outcome.failed(new AppError(ErrorType.NOT_FOUND, "该文件不存在")));

        DownloadEngine.BatchResult result = newEngine(resolver, facade, 1)
                .downloadAll(List.of(sha1File("libraries/com/example/a.jar")),
                        game, staging, null, new AtomicBoolean());

        int candidates = newEngine(resolver, facade, 1).candidateUrls(OFFICIAL_URL).size();
        assertAll(
                () -> assertEquals(4, candidates,
                        "three mirrors plus the official URL must all be candidates"),
                () -> assertEquals(3, DownloadEngine.maxAttempts(),
                        "the retry budget this test reasons about is three attempts"),
                () -> assertEquals(candidates, facade.fetchCalls(),
                        "a NOT_FOUND must be tried once per candidate, not "
                                + DownloadEngine.maxAttempts() + " times per candidate"),
                () -> assertEquals(candidates, Set.copyOf(facade.fetchedUrls()).size(),
                        "each attempt must target a distinct candidate URL"),
                () -> assertEquals(Set.of("libraries/com/example/a.jar"), result.failures().keySet(),
                        "the file must be recorded as failed once every candidate is exhausted"));
    }

    @Test
    @DisplayName("when every candidate URL fails the file appears in failures exactly once")
    void allCandidatesFailingRecordsTheFileInFailures() {
        FakeFacade facade = new FakeFacade((url, attempt, tempFile) ->
                FileDownloader.Outcome.failed(new AppError(ErrorType.NOT_FOUND, "该文件不存在")));

        DownloadEngine.BatchResult result = engine(facade)
                .downloadAll(List.of(sha1File("libraries/com/example/a.jar")),
                        game, staging, null, new AtomicBoolean());

        assertAll(
                () -> assertEquals(1, result.failures().size(),
                        "the single failed file must be recorded exactly once"),
                () -> assertEquals(0, result.completed().size(),
                        "a file whose every candidate failed is not completed"),
                () -> assertEquals(0, result.skipped().size(),
                        "a failed file is not skipped"),
                () -> assertFalse(result.ok(), "a failed file makes the batch not ok"));
    }

    @Test
    @DisplayName("mirror candidates are offered before the official URL")
    void candidateUrlsPutsMirrorsBeforeTheOfficialUrl() {
        StubResolver resolver = new StubResolver(true, mirror("m1", 1), mirror("m2", 2));

        List<URI> candidates = newEngine(resolver, new FakeFacade(writeAndSucceed(ABC)), 1)
                .candidateUrls(OFFICIAL_URL);

        assertAll(
                () -> assertEquals(3, candidates.size(),
                        "two mirrors plus the official URL must be offered"),
                () -> assertEquals(URI.create("https://m1.example.invalid/mirror/"
                                + "resources.download.minecraft.net/ab/abcdef"),
                        candidates.get(0), "the first mirror must be tried first"),
                () -> assertEquals(URI.create("https://m2.example.invalid/mirror/"
                                + "resources.download.minecraft.net/ab/abcdef"),
                        candidates.get(1), "the second mirror must follow"),
                () -> assertEquals(OFFICIAL_URL, candidates.get(2),
                        "the official URL must always be kept as the last resort"));
    }

    @Test
    @DisplayName("a lower-priority mirror must not be tried before a higher-priority one")
    void candidateUrlsTriesLowerPriorityMirrorFirst() {
        // Fails today: DefaultSourceResolver.allSources() (line 233-236) returns
        // CREEPERHOST (priority 20) before BMCLAPI (priority 10), although
        // SourceResolver#allSources documents "in priority order". The engine walks
        // that list in order, so every libraries.minecraft.net download is offered to
        // the priority-20 proxy first. Asserted here rather than in app.source because
        // candidateUrls is the observable consequence.
        DownloadEngine engine = newEngine(DefaultSourceResolver.withMirror(),
                new FakeFacade(writeAndSucceed(ABC)), 1);

        List<URI> candidates = engine.candidateUrls(
                URI.create("https://libraries.minecraft.net/com/example/a.jar"));

        int bmclapi = indexOfHost(candidates, "bmclapi2.bangbang93.com");
        int creeperhost = indexOfHost(candidates, "maven.creeperhost.net");
        assertAll(
                () -> assertEquals(3, candidates.size(),
                        "both verified maven routes plus the official URL must be offered"),
                () -> assertTrue(bmclapi >= 0, "the priority-10 mirror must be a candidate: "
                        + candidates),
                () -> assertTrue(creeperhost >= 0, "the priority-20 mirror must be a candidate: "
                        + candidates),
                () -> assertTrue(bmclapi < creeperhost,
                        "priority 10 (bmclapi, index " + bmclapi + ") must be tried before "
                                + "priority 20 (creeperhost, index " + creeperhost
                                + "); actual order: " + candidates));
    }

    @Test
    @DisplayName("with mirrors disabled only the vendor URL is used")
    void mirrorsDisabledReturnsOnlyTheOfficialUrl() {
        StubResolver resolver = new StubResolver(false, mirror("m1", 1), mirror("m2", 2));

        List<URI> candidates = newEngine(resolver, new FakeFacade(writeAndSucceed(ABC)), 1)
                .candidateUrls(OFFICIAL_URL);

        assertAll(
                () -> assertEquals(1, candidates.size(),
                        "official-only mode must not offer any mirror"),
                () -> assertEquals(OFFICIAL_URL, candidates.get(0),
                        "the vendor URL must be used verbatim"));
    }

    @Test
    @DisplayName("cancellation during the batch stops the remaining files before they are fetched")
    void cancellationStopsRemainingDownloads() {
        // Concurrency 1 makes the interleaving deterministic: the first worker sets
        // the flag, and the engine must then refuse to start files two and three.
        // With a wider pool an already-running worker cannot be stopped, which is
        // expected (cancellation is cooperative), so a wider pool would only make
        // this assertion flaky rather than stronger.
        AtomicBoolean cancelled = new AtomicBoolean();
        FakeFacade facade = new FakeFacade((url, attempt, tempFile) -> {
            FileDownloader.Outcome outcome = writeAndSucceed(ABC).fetch(url, attempt, tempFile);
            cancelled.set(true);
            return outcome;
        });
        List<ManagedFile> files = List.of(
                sha1File("libraries/one.jar"),
                sha1File("libraries/two.jar"),
                sha1File("libraries/three.jar"));

        DownloadEngine.BatchResult result = newEngine(new StubResolver(true), facade, 1)
                .downloadAll(files, game, staging, null, cancelled);

        assertAll(
                () -> assertEquals(1, facade.fetchCalls(),
                        "once cancelled, no further file may be fetched"),
                () -> assertEquals(1, result.completed().size(),
                        "the file that had already finished stays completed"),
                () -> assertEquals(Set.of("libraries/two.jar", "libraries/three.jar"),
                        result.failures().keySet(),
                        "the remaining files must be reported as not started"),
                () -> assertTrue(result.failures().values().stream()
                                .allMatch(error -> error.type() == ErrorType.CANCELLED),
                        "a cancelled file must carry CANCELLED, not a network error"),
                () -> assertFalse(Files.exists(game.resolve("libraries/two.jar")),
                        "a cancelled file must not appear in the game directory"));
    }

    @Test
    @DisplayName("a batch cancelled before it starts fetches nothing")
    void cancellationBeforeStartFetchesNothing() {
        FakeFacade facade = new FakeFacade(writeAndSucceed(ABC));
        AtomicBoolean cancelled = new AtomicBoolean(true);

        DownloadEngine.BatchResult result = newEngine(new StubResolver(true), facade, 1)
                .downloadAll(List.of(sha1File("libraries/one.jar"),
                        sha1File("libraries/two.jar")), game, staging, null, cancelled);

        assertAll(
                () -> assertEquals(0, facade.fetchCalls(),
                        "a pre-cancelled batch must not open a single download"),
                () -> assertTrue(result.completed().isEmpty(), "nothing may be completed"),
                () -> assertEquals(2, result.failures().size(),
                        "every file must be accounted for as cancelled"),
                () -> assertTrue(result.failures().values().stream()
                                .allMatch(error -> error.type() == ErrorType.CANCELLED),
                        "the recorded reason must be CANCELLED"));
    }

    @Test
    @DisplayName("de-duplication keeps the first occurrence and ignores path case")
    void deduplicateKeepsFirstOccurrenceCaseInsensitively() {
        ManagedFile first = ManagedFile.produced("Libraries/Foo.jar");
        ManagedFile duplicate = ManagedFile.produced("libraries/foo.jar");
        ManagedFile other = ManagedFile.produced("libraries/bar.jar");

        List<ManagedFile> unique = DownloadEngine.deduplicate(List.of(first, duplicate, other));

        assertAll(
                () -> assertEquals(2, unique.size(),
                        "two paths differing only by case are one target file"),
                () -> assertEquals("Libraries/Foo.jar", unique.get(0).relativePath(),
                        "the first occurrence must win, with its original casing"),
                () -> assertEquals("libraries/bar.jar", unique.get(1).relativePath(),
                        "unrelated files must keep their order"));
    }

    @Test
    @DisplayName("every planned file is accounted for even when a download raises an unchecked error")
    void aThrowingDownloadStillAccountsForEveryFile() throws IOException {
        // Fails today: DownloadEngine.java:202-206 catches ExecutionException from
        // future.get() and only logs it, so the file is added to neither completed,
        // skipped, nor failures. BatchResult.ok() then returns true (failures is
        // empty) and totalFiles() is short by one, which means the installer reports
        // a successful install while an artifact is missing. An unchecked error is
        // reachable: FileDownloader.Outcome's compact constructor throws
        // IllegalArgumentException("a failed outcome must not carry a file") and any
        // facade implementation could trip it.
        FakeFacade facade = new FakeFacade((url, attempt, tempFile) -> {
            if (url.getPath().endsWith("boom.jar")) {
                throw new IllegalStateException("test double exploded");
            }
            return writeAndSucceed(ABC).fetch(url, attempt, tempFile);
        });
        List<ManagedFile> files = List.of(
                file("libraries/ok.jar", URI.create("https://example.invalid/ok.jar")),
                file("libraries/boom.jar", URI.create("https://example.invalid/boom.jar")));

        DownloadEngine.BatchResult result = newEngine(new StubResolver(true), facade, 1)
                .downloadAll(files, game, staging, null, new AtomicBoolean());

        assertAll(
                () -> assertEquals(2, result.totalFiles(),
                        "completed + skipped + failures must cover every planned file, "
                                + "otherwise the result silently loses one; actual "
                                + "completed=" + result.completed().size()
                                + " skipped=" + result.skipped().size()
                                + " failures=" + result.failures().size()),
                () -> assertFalse(result.ok(),
                        "a file that was never downloaded must not let the batch report ok()"),
                () -> assertTrue(result.failures().containsKey("libraries/boom.jar"),
                        "the file whose download threw must be reported as failed: "
                                + result.failures().keySet()));
    }

    @Test
    @DisplayName("progress listener is invoked during downloads as bytes and tasks advance")
    void progressListenerFiresDuringDownload() {
        DownloadEngine.HttpClientFacade reportingFacade = new DownloadEngine.HttpClientFacade() {
            @Override
            public FileDownloader.Outcome fetch(
                    URI url,
                    FileIntegrity integrity,
                    Path tempFile,
                    FileDownloader.ProgressListener progress,
                    AtomicBoolean cancelled) {
                if (progress != null) {
                    progress.onBytes(2);
                    progress.onBytes(3);
                }
                writeFile(tempFile, ABC);
                return FileDownloader.Outcome.success(tempFile, 3, true);
            }

            @Override
            public int statusOf(URI url) {
                return -1;
            }
        };
        ManagedFile f = sha1File("libraries/com/example/progress.jar");
        Map<String, DownloadTask> tasks = Map.of(
                f.deduplicationKey(), new DownloadTask(f.relativePath(), f));
        AtomicInteger notifications = new AtomicInteger();

        DownloadEngine.BatchResult result = engine(reportingFacade).downloadAll(
                List.of(f), game, staging, tasks, new AtomicBoolean(),
                notifications::incrementAndGet);

        assertTrue(result.ok());
        assertTrue(notifications.get() >= 3,
                "expected at least byte progress + task completion notifications, got "
                        + notifications.get());
        assertEquals(TaskState.SUCCEEDED, tasks.get(f.deduplicationKey()).state());
    }

    @Test
    @DisplayName("setConcurrency clamps bounds and activeTransferredBytes excludes skipped files")
    void concurrencyClampAndNetworkBytesTracking() {
        DownloadEngine.HttpClientFacade reportingFacade = new DownloadEngine.HttpClientFacade() {
            @Override
            public FileDownloader.Outcome fetch(
                    URI url,
                    FileIntegrity integrity,
                    Path tempFile,
                    FileDownloader.ProgressListener progress,
                    AtomicBoolean cancelled) {
                if (progress != null) {
                    progress.onBytes(ABC.length());
                }
                writeFile(tempFile, ABC);
                return FileDownloader.Outcome.success(tempFile, ABC.length(), true);
            }

            @Override
            public int statusOf(URI url) {
                return -1;
            }
        };

        DownloadEngine eng = engine(reportingFacade);
        eng.setConcurrency(32);
        assertEquals(32, eng.concurrency());
        eng.setConcurrency(999);
        assertEquals(64, eng.concurrency());
        eng.setConcurrency(0);
        assertEquals(1, eng.concurrency());

        ManagedFile skippedFile = sha1File("libraries/com/example/already.jar");
        ManagedFile freshFile = sha1File("libraries/com/example/fresh.jar");
        Path skippedTarget = game.resolve(skippedFile.relativePath());
        try {
            Files.createDirectories(skippedTarget.getParent());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        writeFile(skippedTarget, ABC);

        DownloadEngine.BatchResult result = eng.downloadAll(
                List.of(skippedFile, freshFile), game, staging, null, new AtomicBoolean());

        assertTrue(result.ok());
        assertEquals(1, result.skipped().size());
        assertEquals(1, result.completed().size());
        assertEquals(ABC.length(), eng.activeTransferredBytes());
    }

    // ------------------------------------------------------------------
    // Test doubles.
    // ------------------------------------------------------------------

    /** Writes {@code content} to the temp path and reports a verified success. */
    private static FetchHandler writeAndSucceed(String content) {
        return (url, attempt, tempFile) -> {
            writeFile(tempFile, content);
            return FileDownloader.Outcome.success(tempFile, content.length(), true);
        };
    }

    private static void writeFile(Path path, String content) {
        try {
            Files.writeString(path, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("test double could not write " + path, e);
        }
    }

    private static ManagedFile sha1File(String relativePath) {
        return new ManagedFile(relativePath, FileIntegrity.ofSha1(3, ABC_SHA1), OFFICIAL_URL, false);
    }

    private static ManagedFile file(String relativePath, URI url) {
        // The declared integrity matches the body the fake facade writes, so these
        // tests stay honest about what the plan claims: verification itself is the
        // facade's job and is covered in FileDownloaderTest.
        return new ManagedFile(relativePath, FileIntegrity.ofSha1(3, ABC_SHA1), url, false);
    }

    private static DownloadSource mirror(String id, int priority) {
        return new DownloadSource(id, id + " 镜像",
                URI.create("https://" + id + ".example.invalid/"),
                Set.of(ResourceKind.LIBRARY), priority, true);
    }

    private static DownloadEngine engine(DownloadEngine.HttpClientFacade facade) {
        return newEngine(new StubResolver(true), facade, 2);
    }

    private static DownloadEngine newEngine(
            SourceResolver resolver, DownloadEngine.HttpClientFacade facade, int concurrency) {
        return new DownloadEngine(facade, resolver, AppLogger.noop(), concurrency, "MCXZ/test");
    }

    private static int indexOfHost(List<URI> uris, String host) {
        for (int i = 0; i < uris.size(); i++) {
            if (host.equals(uris.get(i).getHost())) {
                return i;
            }
        }
        return -1;
    }

    /** Stub for the {@code downloadOne} seam. */
    @FunctionalInterface
    private interface FetchHandler {
        FileDownloader.Outcome fetch(URI url, int attempt, Path tempFile);
    }

    /**
     * A facade that records every call and delegates the body to a handler, so a
     * test can say "the first attempt times out, the second succeeds" without any
     * real HTTP.
     */
    private static final class FakeFacade implements DownloadEngine.HttpClientFacade {

        private final FetchHandler handler;

        private final List<URI> fetched = Collections.synchronizedList(new ArrayList<>());

        private final Map<String, AtomicInteger> attemptsPerUrl = new ConcurrentHashMap<>();

        private final AtomicInteger statusCalls = new AtomicInteger();

        FakeFacade(FetchHandler handler) {
            this.handler = handler;
        }

        @Override
        public FileDownloader.Outcome fetch(
                URI url,
                FileIntegrity integrity,
                Path tempFile,
                FileDownloader.ProgressListener progress,
                AtomicBoolean cancelled) {
            fetched.add(url);
            int attempt = attemptsPerUrl
                    .computeIfAbsent(url.toString(), key -> new AtomicInteger())
                    .incrementAndGet();
            return handler.fetch(url, attempt, tempFile);
        }

        @Override
        public int statusOf(URI url) {
            statusCalls.incrementAndGet();
            return -1;
        }

        int fetchCalls() {
            return fetched.size();
        }

        List<URI> fetchedUrls() {
            return List.copyOf(fetched);
        }

        int statusCalls() {
            return statusCalls.get();
        }
    }

    /**
     * A resolver with an explicit catalogue, so a test controls how many candidate
     * URLs exist and therefore how many facade calls to expect.
     */
    private static final class StubResolver implements SourceResolver {

        private final boolean mirrorsEnabled;

        private final boolean mirrorFirst;

        private final List<DownloadSource> sources;

        StubResolver(boolean mirrorsEnabled, DownloadSource... sources) {
            this(mirrorsEnabled, false, sources);
        }

        StubResolver(boolean mirrorsEnabled, boolean mirrorFirst, DownloadSource... sources) {
            this.mirrorsEnabled = mirrorsEnabled;
            this.mirrorFirst = mirrorFirst;
            this.sources = List.of(sources);
        }

        @Override
        public List<DownloadSource> sourcesFor(ResourceKind kind) {
            return sources;
        }

        @Override
        public Optional<URI> resolve(
                ResourceKind kind, DownloadSource source, ResourceRequest logical) {
            return Optional.empty();
        }

        @Override
        public Optional<URI> retarget(URI absolute, DownloadSource source) {
            if (source.isOfficial()) {
                return Optional.empty();
            }
            return Optional.of(URI.create(source.baseUri()
                    + "mirror/" + absolute.getHost() + absolute.getPath()));
        }

        @Override
        public List<DownloadSource> allSources() {
            return sources;
        }

        @Override
        public boolean useMirrors() {
            return mirrorsEnabled;
        }

        @Override
        public boolean preferMirrorFirst() {
            return mirrorFirst;
        }
    }
}
