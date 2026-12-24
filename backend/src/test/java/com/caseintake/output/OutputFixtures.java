package com.caseintake.output;

import com.caseintake.catalog.CatalogLoader;
import com.caseintake.catalog.FieldCatalog;
import com.caseintake.catalog.FieldDefinition;
import com.caseintake.catalog.FieldType;
import com.caseintake.provenance.DocumentText;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * The supplied D01 example and its document and catalog, plus a table of invalid outputs made by changing one
 * thing in the example. Fields are chosen by catalog type, never by id.
 */
final class OutputFixtures {

    static final JsonMapper JSON = JsonMapper.builder().build();

    static final Path REPO = repoRoot();
    static final FieldCatalog CATALOG = CatalogLoader.load(REPO.resolve("catalog/field_catalog.json"));
    static final ObjectNode EXAMPLE = readObject(REPO.resolve("schema/EXAMPLE-output-D01.json"));
    static final DocumentText DOCUMENT = readDocument(EXAMPLE.get("document_id").asText());

    private OutputFixtures() {
    }

    /** A fresh, editable copy of the supplied example. */
    static ObjectNode example() {
        return EXAMPLE.deepCopy();
    }

    /**
     * One invalid output.
     *
     * @param schemaInvalid whether the supplied schema itself rejects it (else only our contract does)
     * @param path          JSON Pointer the violation must name
     * @param message       part of the violation message
     */
    record Invalid(String name, boolean schemaInvalid, String path, String message, BiConsumer<ObjectNode, Ctx> change) {
        ObjectNode apply() {
            ObjectNode json = example();
            change.accept(json, new Ctx(json));
            return json;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** Helpers for one mutated copy, so changes read as sentences. */
    record Ctx(ObjectNode root) {
        ObjectNode case0() {
            return (ObjectNode) root.get("cases").get(0);
        }

        ObjectNode fields() {
            return (ObjectNode) case0().get("fields");
        }

        /** The first catalog field of a type that the example has extracted. */
        String idOfType(FieldType type) {
            for (FieldDefinition f : CATALOG.fields()) {
                if (f.type() == type && fields().has(f.id())) return f.id();
            }
            throw new IllegalStateException("example has no extracted " + type + " field");
        }

        /** The first string field with a pattern. */
        String idWithPattern() {
            for (FieldDefinition f : CATALOG.fields()) {
                if (f.validation().pattern() != null && fields().has(f.id())) return f.id();
            }
            throw new IllegalStateException("no patterned field");
        }

        String firstId() {
            return fields().fieldNames().next();
        }

        ObjectNode field(String id) {
            return (ObjectNode) fields().get(id);
        }

        ObjectNode firstField() {
            return field(firstId());
        }

        ObjectNode firstProvenance() {
            return (ObjectNode) firstField().get("provenance").get(0);
        }

        /** Makes a field unknown, as a valid starting point. */
        ObjectNode makeUnknown(String id) {
            ObjectNode f = field(id);
            f.removeAll();
            f.put("status", "unknown");
            return f;
        }
    }

    static String pathOf(String fieldId) {
        return "/cases/0/fields/" + fieldId;
    }

    /** Every invalid output, each one change away from the valid example. */
    static List<Invalid> invalidOutputs() {
        List<Invalid> list = new ArrayList<>();
        // --- the schema rejects these ---
        list.add(new Invalid("missing document_id", true, "", "'document_id' is missing", (j, c) -> j.remove("document_id")));
        list.add(new Invalid("missing catalog_version", true, "", "'catalog_version' is missing", (j, c) -> j.remove("catalog_version")));
        list.add(new Invalid("missing cases", true, "", "'cases' is missing", (j, c) -> j.remove("cases")));
        list.add(new Invalid("extra top-level property", true, "", "'manifest' is not allowed",
                (j, c) -> j.putObject("manifest").put("document_sha256", "abc")));
        list.add(new Invalid("document_id is a number", true, "/document_id", "must be a string", (j, c) -> j.put("document_id", 1)));
        list.add(new Invalid("model is a number", true, "/model", "must be a string", (j, c) -> j.put("model", 3)));
        list.add(new Invalid("flags is a string", true, "/flags", "must be an array", (j, c) -> j.put("flags", "none")));
        list.add(new Invalid("flag is a number", true, "/flags/0", "must be a string", (j, c) -> j.putArray("flags").add(7)));
        list.add(new Invalid("cases is an object", true, "/cases", "must be an array", (j, c) -> j.putObject("cases")));
        list.add(new Invalid("case is a string", true, "/cases/0", "must be an object", (j, c) -> ((ArrayNode) j.get("cases")).set(0, "case")));
        list.add(new Invalid("case_index missing", true, "/cases/0", "'case_index' is missing", (j, c) -> c.case0().remove("case_index")));
        list.add(new Invalid("case_index negative", true, "/cases/0/case_index", "at least 0", (j, c) -> c.case0().put("case_index", -1)));
        list.add(new Invalid("case_index is a string", true, "/cases/0/case_index", "must be an integer", (j, c) -> c.case0().put("case_index", "0")));
        list.add(new Invalid("case_index is fractional", true, "/cases/0/case_index", "must be an integer", (j, c) -> c.case0().put("case_index", 0.5)));
        list.add(new Invalid("extra case property", true, "/cases/0", "'patient' is not allowed", (j, c) -> c.case0().put("patient", "x")));
        list.add(new Invalid("label is a number", true, "/cases/0/label", "must be a string", (j, c) -> c.case0().put("label", 1)));
        list.add(new Invalid("fields missing", true, "/cases/0", "'fields' is missing", (j, c) -> c.case0().remove("fields")));
        list.add(new Invalid("fields is an array", true, "/cases/0/fields", "must be an object", (j, c) -> c.case0().putArray("fields")));
        list.add(new Invalid("field is a string", true, "/cases/0/fields/FIRST", "must be an object",
                (j, c) -> c.fields().put(c.firstId(), "MK")));
        list.add(new Invalid("status missing", true, "/cases/0/fields/FIRST", "'status' is missing", (j, c) -> c.firstField().remove("status")));
        list.add(new Invalid("status not allowed", true, "/cases/0/fields/FIRST/status", "must be one of", (j, c) -> c.firstField().put("status", "found")));
        list.add(new Invalid("status is a number", true, "/cases/0/fields/FIRST/status", "must be one of", (j, c) -> c.firstField().put("status", 1)));
        list.add(new Invalid("extra field property", true, "/cases/0/fields/FIRST", "'evidence' is not allowed", (j, c) -> c.firstField().put("evidence", "x")));
        list.add(new Invalid("confidence not allowed", true, "/cases/0/fields/FIRST/confidence", "must be one of", (j, c) -> c.firstField().put("confidence", "certain")));
        list.add(new Invalid("note is a number", true, "/cases/0/fields/FIRST/note", "must be a string", (j, c) -> c.firstField().put("note", 2)));
        list.add(new Invalid("provenance is an object", true, "/cases/0/fields/FIRST/provenance", "must be an array", (j, c) -> c.firstField().putObject("provenance")));
        list.add(new Invalid("provenance is empty", true, "/cases/0/fields/FIRST/provenance", "at least 1 item", (j, c) -> c.firstField().putArray("provenance")));
        list.add(new Invalid("provenance quote missing", true, "/cases/0/fields/FIRST/provenance/0", "'quote' is missing", (j, c) -> c.firstProvenance().remove("quote")));
        list.add(new Invalid("provenance start missing", true, "/cases/0/fields/FIRST/provenance/0", "'start' is missing", (j, c) -> c.firstProvenance().remove("start")));
        list.add(new Invalid("provenance end missing", true, "/cases/0/fields/FIRST/provenance/0", "'end' is missing", (j, c) -> c.firstProvenance().remove("end")));
        list.add(new Invalid("provenance extra property", true, "/cases/0/fields/FIRST/provenance/0", "'line' is not allowed", (j, c) -> c.firstProvenance().put("line", 3)));
        list.add(new Invalid("provenance start negative", true, "/cases/0/fields/FIRST/provenance/0/start", "at least 0", (j, c) -> c.firstProvenance().put("start", -1)));
        list.add(new Invalid("provenance end zero", true, "/cases/0/fields/FIRST/provenance/0/end", "at least 1", (j, c) -> c.firstProvenance().put("end", 0)));
        list.add(new Invalid("provenance start is a string", true, "/cases/0/fields/FIRST/provenance/0/start", "must be an integer", (j, c) -> c.firstProvenance().put("start", "276")));
        list.add(new Invalid("provenance page zero", true, "/cases/0/fields/FIRST/provenance/0/page", "at least 1", (j, c) -> c.firstProvenance().put("page", 0)));
        list.add(new Invalid("provenance quote is a number", true, "/cases/0/fields/FIRST/provenance/0/quote", "must be a string", (j, c) -> c.firstProvenance().put("quote", 5)));

        // --- schema-valid, but our contract rejects these ---
        list.add(new Invalid("extracted without value", false, "/cases/0/fields/FIRST/value", "required when status is extracted", (j, c) -> c.firstField().remove("value")));
        list.add(new Invalid("extracted with null value", false, "/cases/0/fields/FIRST/value", "required when status is extracted", (j, c) -> c.firstField().putNull("value")));
        list.add(new Invalid("extracted without confidence", false, "/cases/0/fields/FIRST/confidence", "required when status is extracted", (j, c) -> c.firstField().remove("confidence")));
        list.add(new Invalid("extracted without provenance", false, "/cases/0/fields/FIRST/provenance", "required when status is extracted", (j, c) -> c.firstField().remove("provenance")));
        list.add(new Invalid("unknown with value", false, "/cases/0/fields/FIRST/value", "absent when status is unknown",
                (j, c) -> c.makeUnknown(c.firstId()).put("value", "MK")));
        list.add(new Invalid("unknown with null value", false, "/cases/0/fields/FIRST/value", "absent when status is unknown",
                (j, c) -> c.makeUnknown(c.firstId()).putNull("value")));
        list.add(new Invalid("unknown with confidence", false, "/cases/0/fields/FIRST/confidence", "absent when status is unknown",
                (j, c) -> c.makeUnknown(c.firstId()).put("confidence", "low")));
        list.add(new Invalid("unknown with provenance", false, "/cases/0/fields/FIRST/provenance", "absent when status is unknown",
                (j, c) -> c.makeUnknown(c.firstId()).putArray("provenance").addObject().put("quote", "Mrs M.K.").put("start", 276).put("end", 284)));
        list.add(new Invalid("conflict with value", false, "/cases/0/fields/FIRST/value", "absent when status is conflict",
                (j, c) -> c.makeUnknown(c.firstId()).put("status", "conflict").put("note", "MK or MJ").put("value", "MK")));
        list.add(new Invalid("conflict without note", false, "/cases/0/fields/FIRST/note", "must list the conflicting values",
                (j, c) -> c.makeUnknown(c.firstId()).put("status", "conflict")));
        list.add(new Invalid("catalog field missing", false, "/cases/0/fields", "is missing", (j, c) -> c.fields().remove(c.firstId())));
        list.add(new Invalid("field not in catalog", false, "/cases/0/fields/patient_weight", "is not a catalog field",
                (j, c) -> c.fields().putObject("patient_weight").put("status", "unknown")));
        list.add(new Invalid("value fails the catalog pattern", false, "/cases/0/fields/PATTERN/value", "does not match pattern",
                (j, c) -> c.field(c.idWithPattern()).put("value", "M.K.")));
        list.add(new Invalid("value of the wrong type", false, "/cases/0/fields/INTEGER/value", "number expected",
                (j, c) -> c.field(c.idOfType(FieldType.INTEGER)).put("value", "54")));
        list.add(new Invalid("integer written as float", false, "/cases/0/fields/INTEGER/value", "must be written as 54",
                (j, c) -> c.field(c.idOfType(FieldType.INTEGER)).put("value", 54.0)));
        list.add(new Invalid("coded value not an option", false, "/cases/0/fields/CODED/value", "not an option code",
                (j, c) -> c.field(c.idOfType(FieldType.CODED)).put("value", "Female")));
        list.add(new Invalid("provenance offsets shifted", false, "/cases/0/fields/FIRST/provenance/0/quote", "but the document's text",
                (j, c) -> c.firstProvenance().put("start", c.firstProvenance().get("start").asInt() + 1)
                        .put("end", c.firstProvenance().get("end").asInt() + 1)));
        list.add(new Invalid("provenance quote paraphrased", false, "/cases/0/fields/FIRST/provenance/0/quote", "but the document's text",
                (j, c) -> c.firstProvenance().put("quote", "Mrs. M.K.")));
        list.add(new Invalid("provenance beyond the document", false, "/cases/0/fields/FIRST/provenance/0", "not inside the document",
                (j, c) -> c.firstProvenance().put("start", 5000).put("end", 5008)));
        list.add(new Invalid("provenance start after end", false, "/cases/0/fields/FIRST/provenance/0", "not inside the document",
                (j, c) -> c.firstProvenance().put("start", 284).put("end", 276)));
        list.add(new Invalid("provenance quote too short", false, "/cases/0/fields/FIRST/provenance/0/quote", "shorter than 3",
                (j, c) -> c.firstProvenance().put("quote", "Mr").put("start", 276).put("end", 278)));
        list.add(new Invalid("catalog_version differs", false, "/catalog_version", "catalog's version", (j, c) -> j.put("catalog_version", "0.9")));
        list.add(new Invalid("document_id blank", false, "/document_id", "must not be blank", (j, c) -> j.put("document_id", " ")));
        list.add(new Invalid("case_index not the position", false, "/cases/0/case_index", "at position 0", (j, c) -> c.case0().put("case_index", 1)));
        return list;
    }

    /** Replaces the placeholders FIRST, PATTERN, INTEGER and CODED in an expected path with real field ids. */
    static String resolvePath(String path, Ctx ctx) {
        return path.replace("FIRST", ctx.firstId())
                .replace("PATTERN", ctx.idWithPattern())
                .replace("INTEGER", ctx.idOfType(FieldType.INTEGER))
                .replace("CODED", ctx.idOfType(FieldType.CODED));
    }

    private static Path repoRoot() {
        for (Path p = Path.of("").toAbsolutePath(); p != null; p = p.getParent()) {
            if (Files.exists(p.resolve("schema/extraction.schema.json"))) return p;
        }
        throw new IllegalStateException("schema/extraction.schema.json not found above the working directory");
    }

    private static ObjectNode readObject(Path path) {
        try {
            return (ObjectNode) JSON.readTree(path.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static DocumentText readDocument(String documentId) {
        try {
            return DocumentText.fromUtf8(Files.readAllBytes(REPO.resolve("documents/" + documentId + ".txt")));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static JsonNode tree(byte[] json) {
        try {
            return JSON.readTree(json);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
