package io.github.mcxz.app.download;

import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;

/**
 * Fetches small textual resources: the version manifest, version JSONs, loader
 * metadata. Payload downloads go through {@link DownloadEngine} instead.
 *
 * <p>All reads are bounded by a body-size cap. A metadata endpoint that suddenly
 * returns a 2 GB stream must not be allowed to exhaust the heap of a desktop app.
 */
public final class HttpFetcher {

    /** No metadata document in Minecraft's ecosystem is anywhere near this big. */
    private static final long MAX_BODY_BYTES = 32L * 1024 * 1024;

    /**
     * A loader installer jar is the largest object this class will ever pull into
     * memory: Forge and NeoForge ship their install profile inside it, around 7 MB
     * each. The cap is deliberately close to the real size so a mirror that starts
     * streaming something huge is cut off rather than allowed to exhaust the heap.
     */
    private static final long MAX_INSTALLER_BYTES = 64L * 1024 * 1024;

    private final HttpClient client;
    private final Duration requestTimeout;
    private final String userAgent;

    public HttpFetcher(HttpClient client, Duration requestTimeout, String userAgent) {
        this.client = Objects.requireNonNull(client, "client");
        this.requestTimeout = Objects.requireNonNull(requestTimeout, "requestTimeout");
        this.userAgent = Objects.requireNonNull(userAgent, "userAgent");
    }

    public static HttpFetcher create(String userAgent) {
        return new HttpFetcher(HttpClients.createDefault(), Duration.ofSeconds(30), userAgent);
    }

    /**
     * Result of a fetch: either text or a typed error, never both.
     *
     * @param text the body, or {@code null} on failure
     * @param error the failure, or {@code null} on success
     * @param status the HTTP status, or -1 when the request never completed
     */
    public record FetchResult(String text, AppError error, int status, URI finalUri) {
        public boolean ok() {
            return error == null;
        }

        public static FetchResult of(String text, int status, URI finalUri) {
            return new FetchResult(text, null, status, finalUri);
        }

        public static FetchResult failed(AppError error, int status) {
            return new FetchResult(null, error, status, null);
        }
    }

    /**
     * Fetches {@code uri} as UTF-8 text.
     *
     * <p>Never throws for network conditions; the caller decides whether to try
     * the next source. Programming errors (bad URI) also come back as errors so
     * a single bad URL cannot abort a whole install.
     */
    public FetchResult fetchText(URI uri) {
        Objects.requireNonNull(uri, "uri");
        if (!HttpClients.isSecure(uri)) {
            // Mirrors are https-only; a plain-http URL means a bug upstream and
            // must be refused rather than downgraded.
            return FetchResult.failed(new AppError(
                    ErrorType.INTERNAL_ERROR,
                    "拒绝使用非加密来源",
                    "non-https URI: " + uri.getHost()), -1);
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(requestTimeout)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json, text/plain, */*")
                .GET()
                .build();
        try {
            HttpResponse<byte[]> response =
                    client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            byte[] body = response.body();
            if (body.length > MAX_BODY_BYTES) {
                return FetchResult.failed(new AppError(
                        ErrorType.METADATA_INVALID,
                        "服务端返回的元数据异常巨大",
                        "body " + body.length + " bytes from " + uri.getHost()), response.statusCode());
            }
            int status = response.statusCode();
            if (status != 200) {
                return FetchResult.failed(errorForStatus(status, uri), status);
            }
            return FetchResult.of(new String(body, StandardCharsets.UTF_8), status, response.uri());
        } catch (java.net.http.HttpConnectTimeoutException e) {
            return FetchResult.failed(new AppError(
                    ErrorType.TIMEOUT,
                    "连接 " + uri.getHost() + " 超时",
                    "connect timeout", e), -1);
        } catch (java.net.http.HttpTimeoutException e) {
            return FetchResult.failed(new AppError(
                    ErrorType.TIMEOUT,
                    "从 " + uri.getHost() + " 读取超时",
                    "request timeout", e), -1);
        } catch (java.net.ConnectException e) {
            return FetchResult.failed(new AppError(
                    ErrorType.NETWORK_UNREACHABLE,
                    "无法连接到 " + uri.getHost(),
                    "connect refused/unreachable", e), -1);
        } catch (java.io.IOException e) {
            // Also covers SSLHandshakeException, UnknownHostException, etc.
            return FetchResult.failed(AppError.of(
                    ErrorType.NETWORK_UNREACHABLE,
                    "访问 " + uri.getHost() + " 失败",
                    e), -1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return FetchResult.failed(new AppError(
                    ErrorType.CANCELLED,
                    "操作已中断",
                    "interrupted during fetch", e), -1);
        }
    }

    /**
     * Fetches {@code uri} into memory as bytes.
     *
     * <p>This exists for loader installers that carry their own metadata: Forge and
     * NeoForge publish {@code install_profile.json} and {@code version.json} only
     * inside the jar, with no text endpoint beside it. Reading the jar is reading
     * metadata, not downloading a payload — the payload still goes through
     * {@link DownloadEngine} so it lands verified on disk.
     *
     * <p>Never throws for network conditions; inspect {@link BytesResult#ok()}.
     */
    public BytesResult fetchBytes(URI uri) {
        Objects.requireNonNull(uri, "uri");
        if (!HttpClients.isSecure(uri)) {
            return BytesResult.failed(new AppError(
                    ErrorType.INTERNAL_ERROR,
                    "拒绝使用非加密来源",
                    "non-https URI: " + uri.getHost()), -1);
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMinutes(2))
                .header("User-Agent", userAgent)
                .header("Accept", "application/java-archive, application/octet-stream, */*")
                .GET()
                .build();
        try {
            HttpResponse<byte[]> response =
                    client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            byte[] body = response.body();
            if (body.length > MAX_INSTALLER_BYTES) {
                return BytesResult.failed(new AppError(
                        ErrorType.HTTP_ERROR,
                        "服务端返回的文件异常巨大",
                        "body " + body.length + " bytes from " + uri.getHost()),
                        response.statusCode());
            }
            int status = response.statusCode();
            if (status != 200) {
                return BytesResult.failed(errorForStatus(status, uri), status);
            }
            return BytesResult.of(body, status, response.uri());
        } catch (java.net.http.HttpConnectTimeoutException e) {
            return BytesResult.failed(new AppError(
                    ErrorType.TIMEOUT, "连接 " + uri.getHost() + " 超时", "connect timeout", e), -1);
        } catch (java.net.http.HttpTimeoutException e) {
            return BytesResult.failed(new AppError(
                    ErrorType.TIMEOUT, "从 " + uri.getHost() + " 读取超时", "request timeout", e), -1);
        } catch (java.net.ConnectException e) {
            return BytesResult.failed(new AppError(
                    ErrorType.NETWORK_UNREACHABLE, "无法连接到 " + uri.getHost(),
                    "connect refused/unreachable", e), -1);
        } catch (java.io.IOException e) {
            return BytesResult.failed(AppError.of(
                    ErrorType.NETWORK_UNREACHABLE, "访问 " + uri.getHost() + " 失败", e), -1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return BytesResult.failed(new AppError(
                    ErrorType.CANCELLED, "操作已中断", "interrupted during fetch", e), -1);
        }
    }

    /**
     * Result of a binary fetch.
     *
     * @param body the bytes, or {@code null} on failure
     * @param error the failure, or {@code null} on success
     * @param status the HTTP status, or -1 when the request never completed
     * @param finalUri the URI actually read, after redirects
     */
    public record BytesResult(byte[] body, AppError error, int status, URI finalUri) {

        public boolean ok() {
            return error == null && body != null;
        }

        public static BytesResult of(byte[] body, int status, URI finalUri) {
            return new BytesResult(body, null, status, finalUri);
        }

        public static BytesResult failed(AppError error, int status) {
            return new BytesResult(null, error, status, null);
        }
    }

    private static AppError errorForStatus(int status, URI uri) {        if (status == 404) {
            return new AppError(
                    ErrorType.NOT_FOUND,
                    "该版本或文件在 " + uri.getHost() + " 上不存在",
                    "HTTP 404 for " + uri.getPath());
        }
        if (status == 401 || status == 403) {
            return new AppError(
                    ErrorType.HTTP_ERROR,
                    "服务端拒绝访问（" + status + "）",
                    "HTTP " + status + " for " + uri.getHost(), null);
        }
        if (status == 429) {
            return new AppError(
                    ErrorType.HTTP_ERROR,
                    "请求过于频繁，请稍后重试",
                    "HTTP 429 from " + uri.getHost(), null);
        }
        if (status >= 500) {
            return new AppError(
                    ErrorType.HTTP_ERROR,
                    "服务端错误（" + status + "）",
                    "HTTP " + status + " from " + uri.getHost(), null);
        }
        return new AppError(
                ErrorType.HTTP_ERROR,
                "意外的响应状态（" + status + "）",
                "HTTP " + status + " for " + uri.getPath(), null);
    }

    /** Fetches and reports only whether the resource exists. */
    public int statusOf(URI uri) {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(requestTimeout)
                .header("User-Agent", userAgent)
                .method("HEAD", HttpRequest.BodyPublishers.noBody())
                .build();
        try {
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (IOException e) {
            return -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    public int maxBodyBytes() {
        return (int) Math.min(Integer.MAX_VALUE, MAX_BODY_BYTES);
    }
}
