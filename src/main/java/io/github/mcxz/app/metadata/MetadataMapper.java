package io.github.mcxz.app.metadata;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import java.io.IOException;
import java.util.Locale;

/**
 * A single Jackson configuration shared by every metadata parser.
 *
 * <p>Configured to <strong>fail on unknown fields</strong>? No: Minecraft's
 * metadata gains fields constantly and a strict parser would break on every game
 * release. Instead unknown fields are ignored, but anything the parser
 * <em>requires</em> is validated explicitly so a missing field becomes a typed
 * {@link AppError} rather than a {@code NullPointerException} three layers up.
 */
public final class MetadataMapper {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .configure(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS, false)
            .configure(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION, false);

    private MetadataMapper() {
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }

    public static JsonNode readTree(String json, String what) throws MetadataException {
        try {
            JsonNode node = MAPPER.readTree(json);
            if (node == null || node.isMissingNode()) {
                throw new MetadataException(MetadataMapper.invalid(what, "文档为空"));
            }
            return node;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new MetadataException(
                    MetadataMapper.invalid(what, "不是合法的 JSON：" + e.getOriginalMessage()), e);
        }
    }

    /**
     * Returns a required text field.
     *
     * @throws MetadataException when the field is absent or not textual
     */
    public static String requiredText(JsonNode parent, String field, String what)
            throws MetadataException {
        JsonNode node = parent.get(field);
        if (node == null || node.isNull()) {
            throw new MetadataException(invalid(what, "缺少字段 " + field));
        }
        if (!node.isTextual()) {
            throw new MetadataException(invalid(what, "字段 " + field + " 不是字符串"));
        }
        String value = node.asText();
        if (value.isBlank()) {
            throw new MetadataException(invalid(what, "字段 " + field + " 为空"));
        }
        return value;
    }

    public static String optionalText(JsonNode parent, String field, String fallback) {
        JsonNode node = parent.get(field);
        if (node == null || node.isNull() || !node.isTextual()) {
            return fallback;
        }
        return node.asText();
    }

    public static long optionalLong(JsonNode parent, String field, long fallback) {
        JsonNode node = parent.get(field);
        if (node == null || node.isNull() || !node.isNumber()) {
            return fallback;
        }
        return node.asLong();
    }

    public static boolean optionalBoolean(JsonNode parent, String field, boolean fallback) {
        JsonNode node = parent.get(field);
        if (node == null || node.isNull() || !node.isBoolean()) {
            return fallback;
        }
        return node.asBoolean();
    }

    /**
     * Normalises a hex digest to lower case without a {@code 0x} prefix.
     *
     * <p>Metadata in the wild has mixed case and the occasional leading space;
     * comparing raw strings is how checksum bugs slip through.
     */
    public static String normalizeHex(String hex) {
        if (hex == null) {
            return "";
        }
        String trimmed = hex.trim().toLowerCase(Locale.ROOT);
        return trimmed.startsWith("0x") ? trimmed.substring(2) : trimmed;
    }

    /** Builds the typed error for a malformed metadata document. */
    public static AppError invalid(String what, String reason) {
        return new AppError(
                ErrorType.METADATA_INVALID,
                "版本元数据格式无法识别",
                what + ": " + reason,
                null);
    }

    /** Wraps an IO failure that happened while reading a metadata document. */
    public static MetadataException ioFailure(String what, IOException cause) {
        return new MetadataException(new AppError(
                ErrorType.METADATA_INVALID,
                "无法读取版本元数据",
                what + ": " + cause.getMessage(),
                cause));
    }

    /** Exception carrying a typed domain error. Never caught silently. */
    public static final class MetadataException extends Exception {
        private final AppError error;

        public MetadataException(AppError error) {
            super(error.detail() == null ? error.message() : error.detail());
            this.error = error;
        }

        public MetadataException(AppError error, Throwable cause) {
            super(error.detail() == null ? error.message() : error.detail(), cause);
            this.error = error;
        }

        public AppError error() {
            return error;
        }
    }
}

