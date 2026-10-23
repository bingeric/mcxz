package io.github.mcxz.app.metadata;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mcxz.app.domain.AppError;
import io.github.mcxz.app.domain.ErrorType;
import java.io.IOException;
import java.util.List;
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
                throw new MetadataException(MetadataMapper.invalid(what, "err.metadata.empty"));
            }
            return node;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new MetadataException(
                    MetadataMapper.invalid(what, "err.metadata.invalidJson", e.getOriginalMessage()), e);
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
            throw new MetadataException(invalid(what, "err.metadata.missingField", field));
        }
        if (!node.isTextual()) {
            throw new MetadataException(invalid(what, "err.metadata.fieldNotString", field));
        }
        String value = node.asText();
        if (value.isBlank()) {
            throw new MetadataException(invalid(what, "err.metadata.fieldEmpty", field));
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

    /**
     * Builds the typed error for a malformed metadata document.
     *
     * <p>{@code what} names the document ("version json", "asset index") and is kept
     * as the untranslated detail: it is a stable identifier that shows up in logs and
     * bug reports, so translating it would make searches harder, not easier.
     */
    public static AppError invalid(String what, String messageKey, Object... args) {
        return new AppError(
                ErrorType.METADATA_INVALID,
                messageKey,
                args.length == 0 ? List.of() : List.of(args),
                what,
                null);
    }

    /** Wraps an IO failure that happened while reading a metadata document. */
    public static MetadataException ioFailure(String what, IOException cause) {
        return new MetadataException(new AppError(
                ErrorType.METADATA_INVALID,
                "err.metadata.read",
                List.of(),
                what + ": " + cause.getClass().getSimpleName() + ": " + cause.getMessage(),
                cause));
    }

    /** Exception carrying a typed domain error. Never caught silently. */
    public static final class MetadataException extends Exception {
        private final AppError error;

        public MetadataException(AppError error) {
            super(error.describe(io.github.mcxz.app.i18n.Messages.ENGLISH));
            this.error = error;
        }

        public MetadataException(AppError error, Throwable cause) {
            super(error.describe(io.github.mcxz.app.i18n.Messages.ENGLISH), cause);
            this.error = error;
        }

        public AppError error() {
            return error;
        }
    }
}

