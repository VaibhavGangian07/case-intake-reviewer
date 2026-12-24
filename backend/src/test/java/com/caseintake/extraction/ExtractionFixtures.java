package com.caseintake.extraction;

import com.caseintake.catalog.CatalogLoader;
import com.caseintake.catalog.FieldCatalog;
import com.caseintake.catalog.FieldDefinition;
import com.caseintake.llm.ModelCallException;
import com.caseintake.llm.ModelResponse;
import com.caseintake.llm.gemini.GeminiResponseDecoder;
import com.caseintake.provenance.DocumentText;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Shared inputs: the supplied catalog and documents, and the one real Gemini response recorded by the
 * Checkpoint 1 spike for D01 (copied to test resources; it holds no key).
 */
public final class ExtractionFixtures {

    public static final JsonMapper JSON = JsonMapper.builder().build();
    public static final Path REPO = repoRoot();
    public static final FieldCatalog CATALOG = CatalogLoader.load(REPO.resolve("catalog/field_catalog.json"));

    private ExtractionFixtures() {
    }

    public static DocumentText document(String id) {
        try {
            return DocumentText.fromUtf8(Files.readAllBytes(REPO.resolve("documents/" + id + ".txt")));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The raw HTTP body Gemini returned for D01. */
    public static byte[] recordedD01ResponseBody() {
        try (InputStream in = ExtractionFixtures.class.getResourceAsStream("/extraction/gemini-D01-response.json")) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static ModelResponse recordedD01Response() {
        try {
            return GeminiResponseDecoder.decode(200, recordedD01ResponseBody(), Optional.empty());
        } catch (ModelCallException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A fresh, editable copy of the model's D01 answer. */
    public static ObjectNode recordedD01Answer() {
        try {
            return (ObjectNode) JSON.readTree(recordedD01Response().text());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A fresh, editable copy of the supplied catalog's JSON. */
    public static ObjectNode catalogJson() {
        try {
            return (ObjectNode) JSON.readTree(REPO.resolve("catalog/field_catalog.json").toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static FieldCatalog catalog(ObjectNode json) {
        try {
            return CatalogLoader.parse(JSON.writeValueAsBytes(json), "test catalog");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * A model candidate with all four criteria present (quoted as given) and every catalog field unknown, as a
     * starting point for tests that set only what they need.
     */
    public static ObjectNode candidate(FieldCatalog catalog, String label, String identityQuote, String patientQuote,
                                       String reporterQuote, String drugQuote, String eventQuote) {
        ObjectNode c = JSON.createObjectNode().put("label", label).put("identity_quote", identityQuote);
        ObjectNode criteria = c.putObject("minimum_criteria");
        criterion(criteria, "identifiable_patient", patientQuote);
        criterion(criteria, "reporter", reporterQuote);
        criterion(criteria, "suspect_drug", drugQuote);
        criterion(criteria, "adverse_event", eventQuote);
        ObjectNode fields = c.putObject("fields");
        for (FieldDefinition f : catalog.fields()) {
            unknown(fields.putObject(f.id()));
        }
        return c;
    }

    public static ObjectNode answer(ObjectNode... candidates) {
        ObjectNode a = JSON.createObjectNode();
        a.putObject("document_assessment").put("readable", true).put("note", "test");
        var list = a.putArray("candidates");
        for (ObjectNode c : candidates) list.add(c);
        return a;
    }

    public static ObjectNode unknown(ObjectNode field) {
        field.removeAll();
        field.put("status", "unknown").putNull("value").putNull("confidence").putNull("note");
        field.putArray("quotes");
        return field;
    }

    public static ObjectNode extracted(ObjectNode field, Object value, String confidence, String... quotes) {
        field.removeAll();
        field.put("status", "extracted");
        field.set("value", JSON.valueToTree(value));
        field.put("confidence", confidence);
        var q = field.putArray("quotes");
        for (String s : quotes) q.add(s);
        field.putNull("note");
        return field;
    }

    private static void criterion(ObjectNode criteria, String name, String quote) {
        ObjectNode c = criteria.putObject(name).put("status", "present").put("reason", "stated");
        c.putArray("quotes").add(quote);
    }

    private static Path repoRoot() {
        for (Path p = Path.of("").toAbsolutePath(); p != null; p = p.getParent()) {
            if (Files.exists(p.resolve("catalog/field_catalog.json"))) return p;
        }
        throw new IllegalStateException("catalog/field_catalog.json not found above the working directory");
    }
}
