package com.caseintake.extraction;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.llm.ModelRequest;
import com.caseintake.provenance.DocumentText;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Builds the one request per document: the system instruction (template plus catalog-generated statuses and
 * field guide), the user input (the document as delimited, untrusted data) and the catalog-generated schema.
 *
 * <p>The system instruction depends only on the catalog, never on the document, so its hash identifies the prompt
 * version. The document's delimiter tag carries a code taken from the document's own SHA-256: the document
 * cannot contain its own closing tag, and the same document always gives the same request, as replay needs.
 */
public final class ExtractionPrompt {

    /** Bumped whenever the request or response contract changes, so old recordings are not reused by mistake. */
    public static final String CONTRACT_VERSION = "extract-1";
    public static final int MAX_OUTPUT_TOKENS = 16_384;

    static final String TAG = "document";
    private static final String TEMPLATE_RESOURCE = "/prompt/extraction-system.txt";
    private static final String TEMPLATE = loadTemplate();

    private ExtractionPrompt() {
    }

    public static ModelRequest request(FieldCatalog catalog, String documentId, DocumentText document) {
        return new ModelRequest(systemInstruction(catalog), input(documentId, document),
                ResponseSchemaFactory.create(catalog), MAX_OUTPUT_TOKENS);
    }

    public static String systemInstruction(FieldCatalog catalog) {
        return TEMPLATE
                .replace("{{TAG}}", TAG)
                .replace("{{STATUSES}}", statuses(catalog))
                .replace("{{CONFIDENCE_LEVELS}}", String.join(", ", catalog.confidenceLevels()))
                .replace("{{FIELD_GUIDE}}", FieldGuide.render(catalog));
    }

    /** The user turn: the document id, then the document text, unchanged, between the delimiter tags. */
    public static String input(String documentId, DocumentText document) {
        String tag = tagName(document);
        return "Document id: " + documentId + "\n<" + tag + ">\n" + document.text() + "\n</" + tag + ">";
    }

    /** {@code document-} plus the first 16 hex digits of the document's SHA-256. */
    static String tagName(DocumentText document) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(document.text().getBytes(StandardCharsets.UTF_8));
            return TAG + "-" + HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static String statuses(FieldCatalog catalog) {
        return catalog.statuses().entrySet().stream()
                .map((Map.Entry<String, String> e) -> "   - " + e.getKey() + ": " + e.getValue())
                .collect(Collectors.joining("\n"));
    }

    private static String loadTemplate() {
        try (InputStream in = ExtractionPrompt.class.getResourceAsStream(TEMPLATE_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Prompt template " + TEMPLATE_RESOURCE + " is missing from the classpath");
            }
            // Normalized to LF, so a Windows checkout cannot change the prompt.
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
