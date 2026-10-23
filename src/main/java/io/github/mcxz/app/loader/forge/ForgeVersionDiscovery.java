package io.github.mcxz.app.loader.forge;

import io.github.mcxz.app.domain.LoaderId;
import io.github.mcxz.app.loader.LoaderMetaSource;
import io.github.mcxz.app.loader.LoaderVersion;
import io.github.mcxz.app.loader.MetadataFetcher;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Turns a Maven {@code maven-metadata.xml} into the list of loader builds that
 * exist for one Minecraft version.
 *
 * <h2>Why Maven metadata and not a vendor JSON</h2>
 *
 * <p>Forge publishes no JSON document listing its builds: {@code promotions_slim.json}
 * only carries a recommended/latest pointer per Minecraft version and — measured —
 * the copy served by the BMCL mirror is a stale snapshot that stops at 1.15.2 and
 * contains no entry at all for 1.20.1, 1.21.1 or 26.3. The authoritative list is
 * the directory listing of the Maven repository itself, published as
 * {@code maven-metadata.xml}. NeoForge works the same way.
 *
 * <h2>The two version schemes</h2>
 *
 * <p>Versions in that file are strings, and what they mean changed over time:
 *
 * <ul>
 *   <li>Forge — {@code <minecraft>-<loader>}, e.g. {@code 1.20.1-47.4.0}. The
 *       Minecraft version is the prefix, so filtering is a plain
 *       {@code startsWith(mc + "-")}.
 *   <li>NeoForge — the Minecraft version is folded into the leading components:
 *       {@code 21.1.264} belongs to Minecraft {@code 1.21.1} and {@code 26.3.0.95}
 *       to {@code 26.3}. The rule that covers both measured generations is
 *       "drop a leading {@code 1.} from the Minecraft version, then require the
 *       loader version to equal that prefix or start with {@code prefix + "."}".
 * </ul>
 *
 * <p>The rule is deliberately not a parser: it has to work for the generations
 * that already exist ({@code 20.2.x} = MC 1.20.2, {@code 21.1.x} = 1.21.1,
 * {@code 26.3.0.x} = 26.3) without hard-coding a table that will rot.
 *
 * <p>Instances are stateless and safe to share.
 */
public final class ForgeVersionDiscovery {

    /** Maven path of Forge's version index. */
    public static final String FORGE_METADATA_PATH = "net/minecraftforge/forge/maven-metadata.xml";

    /** Maven path of NeoForge's version index. */
    public static final String NEOFORGE_METADATA_PATH = "net/neoforged/neoforge/maven-metadata.xml";

    private final MetadataFetcher fetcher;
    private final LoaderMetaSource mavenMeta;
    private final LoaderId loader;

    /**
     * @param fetcher text fetcher used to read the document
     * @param mavenMeta endpoints of the Maven root, i.e. the list of candidate
     *     {@code URI}s to {@code maven-metadata.xml}; the provider never decides
     *     which mirror that is
     * @param loader {@link LoaderId#FORGE} or {@link LoaderId#NEOFORGE}
     */
    public ForgeVersionDiscovery(MetadataFetcher fetcher, LoaderMetaSource mavenMeta, LoaderId loader) {
        this.fetcher = Objects.requireNonNull(fetcher, "fetcher");
        this.mavenMeta = Objects.requireNonNull(mavenMeta, "mavenMeta");
        this.loader = Objects.requireNonNull(loader, "loader");
        if (loader != LoaderId.FORGE && loader != LoaderId.NEOFORGE) {
            throw new IllegalArgumentException(io.github.mcxz.app.i18n.Messages.english("err.versionDiscovery.loaderNotSupported", "ForgeVersionDiscovery", loader));
        }
    }

    /** The document path this loader publishes its version index at. */
    public String metadataPath() {
        return loader == LoaderId.FORGE ? FORGE_METADATA_PATH : NEOFORGE_METADATA_PATH;
    }

    /**
     * Lists installed-able loader versions for {@code minecraftVersion}, most
     * preferred (newest build) first.
     *
     * @param minecraftVersion the base game version, e.g. {@code "1.20.1"}
     * @return possibly empty, never {@code null}
     * @throws IOException when the document cannot be fetched or parsed
     */
    public List<LoaderVersion> listVersions(String minecraftVersion) throws IOException {
        String requested = normalize(minecraftVersion);
        if (requested.isEmpty()) {
            return List.of();
        }
        String body = fetcher.fetchFirst(mavenMeta, metadataPath());
        List<String> all = parseVersions(body);
        List<String> matching = new ArrayList<>();
        for (String candidate : all) {
            String version = loaderVersionFor(requested, candidate);
            if (version != null) {
                matching.add(version);
            }
        }
        matching.sort(Comparator.comparing(ForgeVersionDiscovery::sortKey).reversed());
        List<LoaderVersion> versions = new ArrayList<>(matching.size());
        for (String version : matching) {
            versions.add(new LoaderVersion(loader, version, loader.displayName() + " " + version, true, List.of(requested)));
        }
        return List.copyOf(versions);
    }

    /**
     * Extracts the loader part of one published version string.
     *
     * @return the loader version, or {@code null} when this entry belongs to a
     *     different Minecraft version
     */
    static String loaderVersionFor(String minecraftVersion, String published) {
        if (published == null) {
            return null;
        }
        String value = published.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (value.toLowerCase(Locale.ROOT).endsWith("-sources")
                || value.toLowerCase(Locale.ROOT).endsWith("-javadoc")) {
            return null;
        }
        String mc = normalize(minecraftVersion);
        if (mc.isEmpty()) {
            return null;
        }
        if (value.regionMatches(true, 0, mc + "-", 0, mc.length() + 1)) {
            String tail = value.substring(mc.length() + 1);
            return tail.isBlank() ? null : tail;
        }
        // NeoForge's folded scheme. "1." is dropped from the Minecraft version, so
        // MC 1.21.1 matches 21.1.x and MC 26.3 matches 26.3.x.y.
        String prefix = mc.startsWith("1.") ? mc.substring(2) : mc;
        if (value.equals(prefix) || value.startsWith(prefix + ".")) {
            return value;
        }
        return null;
    }

    /**
     * Reads every {@code <version>} element of a Maven metadata document.
     *
     * <p>The document is parsed with external entity resolution and DTD support
     * disabled, so a hostile or broken response cannot make the parser read local
     * files.
     *
     * @throws IOException when the body is not well-formed XML
     */
    static List<String> parseVersions(String xml) throws IOException {
        if (xml == null || xml.isBlank()) {
            return List.of();
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            Element root = builder
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
                    .getDocumentElement();
            NodeList nodes = root.getElementsByTagName("version");
            List<String> versions = new ArrayList<>(nodes.getLength());
            for (int index = 0; index < nodes.getLength(); index++) {
                String text = nodes.item(index).getTextContent();
                if (text != null && !text.isBlank()) {
                    versions.add(text.trim());
                }
            }
            return List.copyOf(versions);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(io.github.mcxz.app.i18n.Messages.english("err.versionDiscovery.mavenXml", String.valueOf(e.getMessage())), e);
        }
    }

    /**
     * Sort key that orders build numbers numerically instead of lexically.
     *
     * <p>{@code 47.4.9} must sort before {@code 47.4.10}, and {@code 66.0.9} before
     * {@code 66.0.13} — neither is true for string comparison.
     */
    static String sortKey(String version) {
        String[] parts = version.split("[.+-]");
        StringBuilder key = new StringBuilder(parts.length * 12);
        for (String part : parts) {
            String digits = leadingDigits(part);
            if (digits.isEmpty()) {
                // Keep the text so that a suffix still produces a stable order.
                key.append("999999999999:");
                key.append(part);
            } else {
                key.append(String.format(Locale.ROOT, "%012d", Long.parseLong(digits)));
                String rest = part.substring(digits.length());
                if (!rest.isEmpty()) {
                    key.append(':').append(rest);
                }
            }
            key.append('/');
        }
        return key.toString();
    }

    private static String leadingDigits(String value) {
        int end = 0;
        while (end < value.length() && Character.isDigit(value.charAt(end))) {
            end++;
        }
        return value.substring(0, end);
    }

    private static String normalize(String version) {
        return version == null ? "" : version.trim();
    }
}
