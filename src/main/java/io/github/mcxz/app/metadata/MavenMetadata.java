package io.github.mcxz.app.metadata;

import io.github.mcxz.app.i18n.Messages;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Reads the {@code <versions>} list out of a Maven {@code maven-metadata.xml}.
 *
 * <p>Several artifacts are only published through Maven, with no JSON index
 * anywhere: Forge and NeoForge list their builds this way, and so does the Fabric
 * API. Rather than each caller growing its own XML handling, the parse lives
 * here.
 *
 * <p>The document is untrusted input fetched over the network, so the parser is
 * configured the same way {@code ForgeVersionDiscovery} does it: DOCTYPE support
 * and external entity expansion are switched off before the document is read.
 * That stops an XML bomb or a file-read entity from a hostile mirror.
 *
 * <p>The returned order is the order Maven published, which is what callers rely
 * on to treat the last element as the newest.
 */
public final class MavenMetadata {

    private MavenMetadata() {}

    /**
     * Extracts every {@code <version>} entry of a Maven metadata document.
     *
     * @param xml the raw document
     * @param what a short name for the artifact, used in error messages
     * @return the versions in published order, never {@code null}, possibly empty
     * @throws IOException when the document cannot be parsed at all
     */
    public static List<String> parseVersions(String xml, String what) throws IOException {
        Document document = parse(xml, what);
        NodeList nodes = document.getElementsByTagName("version");
        List<String> versions = new ArrayList<>(nodes.getLength());
        for (int i = 0; i < nodes.getLength(); i++) {
            String text = nodes.item(i).getTextContent();
            if (text != null && !text.isBlank()) {
                versions.add(text.trim());
            }
        }
        return List.copyOf(versions);
    }

    private static Document parse(String xml, String what) throws IOException {
        if (xml == null || xml.isBlank()) {
            throw new IOException(Messages.english("err.loaderApi.emptyMetadata", what));
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            return builder.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException(Messages.english("err.loaderApi.mavenXml", what), e);
        }
    }
}
