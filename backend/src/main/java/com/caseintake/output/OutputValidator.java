package com.caseintake.output;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.catalog.FieldDefinition;
import com.caseintake.catalog.ValueValidator;
import com.caseintake.provenance.DocumentText;
import com.caseintake.provenance.QuoteLocator;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Checks an output against the whole contract: the schema ({@link OutputSchemaValidator}), the rules the schema
 * states only in prose, the catalog and the source document. An output that passes is what the pipeline may
 * write to {@code out/}.
 *
 * <p>Beyond the schema, in its own words where it has them:
 * <ul>
 *   <li><b>extracted</b>: value, confidence and at least one provenance are required ("Required when status is
 *       extracted"). The value must pass the catalog ({@link ValueValidator}) and be in canonical form.</li>
 *   <li><b>unknown</b>: no value, no confidence, no provenance ("No value. Never a guess.").</li>
 *   <li><b>conflict</b>: no value and no confidence; a note listing the candidates is required ("Put the
 *       candidates in note"); provenance is optional, to show where the conflicting statements are.</li>
 *   <li>Every catalog field appears in every case, and no other field does ("Every field below must appear in
 *       every case").</li>
 *   <li>{@code catalog_version} is the catalog's; {@code document_id} is not blank; {@code case_index} is each
 *       case's position, 0, 1, 2...</li>
 *   <li>Every provenance span lies in the document, its text is exactly the document's
 *       {@code text[start:end]}, and its quote is long enough for the checker.</li>
 * </ul>
 * None of this names a field id: fields come from the catalog.
 */
public final class OutputValidator {

    private OutputValidator() {
    }

    /** Validates raw output JSON: the schema first, then, if the shape is right, the rest of the contract. */
    public static List<OutputViolation> validate(JsonNode json, FieldCatalog catalog, DocumentText document) {
        List<OutputViolation> schema = OutputSchemaValidator.validate(json);
        if (!schema.isEmpty()) {
            return schema;
        }
        Optional<ExtractionOutput> output = OutputJson.bind(json);
        if (output.isEmpty()) {
            return List.of(new OutputViolation("", "cannot be read as an extraction output"));
        }
        return validate(output.get(), catalog, document);
    }

    /** Validates an output built in memory, including that it serializes to schema-valid JSON. */
    public static List<OutputViolation> validate(ExtractionOutput output, FieldCatalog catalog, DocumentText document) {
        List<OutputViolation> v = new ArrayList<>(OutputSchemaValidator.validate(OutputJson.toTree(output)));
        if (output.documentId() == null || output.documentId().isBlank()) {
            v.add(new OutputViolation("/document_id", "must not be blank"));
        }
        if (!catalog.version().equals(output.catalogVersion())) {
            v.add(new OutputViolation("/catalog_version",
                    "is '" + output.catalogVersion() + "' but the catalog's version is '" + catalog.version() + "'"));
        }
        for (int i = 0; i < output.cases().size(); i++) {
            validateCase(output.cases().get(i), i, "/cases/" + i, catalog, document, v);
        }
        return v;
    }

    private static void validateCase(OutputCase c, int position, String path, FieldCatalog catalog,
                                     DocumentText document, List<OutputViolation> v) {
        if (c.caseIndex() != position) {
            v.add(new OutputViolation(path + "/case_index", "is " + c.caseIndex() + " but the case is at position " + position));
        }
        for (FieldDefinition field : catalog.fields()) {
            if (!c.fields().containsKey(field.id())) {
                v.add(new OutputViolation(path + "/fields", "catalog field '" + field.id() + "' is missing"));
            }
        }
        for (Map.Entry<String, FieldResult> e : c.fields().entrySet()) {
            String fieldPath = path + "/fields/" + OutputSchemaValidator.escape(e.getKey());
            Optional<FieldDefinition> field = catalog.field(e.getKey());
            if (field.isEmpty()) {
                v.add(new OutputViolation(fieldPath, "is not a catalog field"));
                continue;
            }
            validateField(e.getValue(), field.get(), fieldPath, document, v);
        }
    }

    private static void validateField(FieldResult f, FieldDefinition field, String path, DocumentText document,
                                      List<OutputViolation> v) {
        if (f.status() == null) {
            return; // the schema check has reported it
        }
        switch (f.status()) {
            case EXTRACTED -> {
                if (f.value() == null || f.value().isNull()) {
                    v.add(new OutputViolation(path + "/value", "is required when status is extracted"));
                } else {
                    ValueValidator.validate(field, f.value()).ifPresentOrElse(
                            reason -> v.add(new OutputViolation(path + "/value", reason)),
                            () -> {
                                JsonNode canonical = ValueValidator.normalize(field, f.value());
                                if (!canonical.equals(f.value())) {
                                    v.add(new OutputViolation(path + "/value", "must be written as " + canonical));
                                }
                            });
                }
                if (f.confidence() == null) {
                    v.add(new OutputViolation(path + "/confidence", "is required when status is extracted"));
                }
                if (f.provenance() == null || f.provenance().isEmpty()) {
                    v.add(new OutputViolation(path + "/provenance", "is required when status is extracted"));
                }
            }
            case UNKNOWN -> {
                absent(f.value() != null, path + "/value", "unknown", v);
                absent(f.confidence() != null, path + "/confidence", "unknown", v);
                absent(f.provenance() != null, path + "/provenance", "unknown", v);
            }
            case CONFLICT -> {
                absent(f.value() != null, path + "/value", "conflict", v);
                absent(f.confidence() != null, path + "/confidence", "conflict", v);
                if (f.note() == null || f.note().isBlank()) {
                    v.add(new OutputViolation(path + "/note", "must list the conflicting values when status is conflict"));
                }
            }
        }
        if (f.provenance() != null) {
            for (int i = 0; i < f.provenance().size(); i++) {
                validateProvenance(f.provenance().get(i), path + "/provenance/" + i, document, v);
            }
        }
    }

    private static void validateProvenance(Provenance p, String path, DocumentText document, List<OutputViolation> v) {
        if (p.start() < 0 || p.end() <= p.start() || p.end() > document.codePointLength()) {
            v.add(new OutputViolation(path, "span [" + p.start() + ", " + p.end() + ") is not inside the document (length "
                    + document.codePointLength() + ")"));
            return;
        }
        String actual = document.slice(p.start(), p.end());
        if (!actual.equals(p.quote())) {
            v.add(new OutputViolation(path + "/quote", "is \"" + p.quote() + "\" but the document's text at ["
                    + p.start() + ", " + p.end() + ") is \"" + actual + "\""));
        }
        if (!QuoteLocator.isLongEnough(p.quote())) {
            v.add(new OutputViolation(path + "/quote", "is shorter than 3 characters"));
        }
    }

    private static void absent(boolean present, String path, String status, List<OutputViolation> v) {
        if (present) {
            v.add(new OutputViolation(path, "must be absent when status is " + status));
        }
    }
}
