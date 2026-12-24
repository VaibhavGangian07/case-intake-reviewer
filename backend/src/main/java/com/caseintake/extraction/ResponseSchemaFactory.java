package com.caseintake.extraction;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.catalog.FieldDefinition;
import com.caseintake.catalog.FieldOption;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;

/**
 * The JSON Schema for the model's answer, generated from the catalog. Its shape is the one the Checkpoint 1
 * spike proved with Gemini:
 * <pre>
 * {"document_assessment": {"readable": bool, "note": str},
 *  "candidates": [{"label": str, "identity_quote": str,
 *                  "minimum_criteria": {"identifiable_patient": {"status", "quotes", "reason"}, ... 4 criteria},
 *                  "fields": {"&lt;catalog id&gt;": {"status", "value", "confidence", "quotes", "note"}, ...}}]}
 * </pre>
 * Every object is closed and every property required, so the model cannot leave one out; "no value" is an
 * explicit null. Each field's value schema follows its catalog type, options and min/max. Patterns are left to
 * the field guide and to Java: the schema dialect does not promise Python regex semantics.
 */
public final class ResponseSchemaFactory {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ResponseSchemaFactory() {
    }

    public static ObjectNode create(FieldCatalog catalog) {
        ObjectNode criterion = object();
        ObjectNode criterionProps = criterion.putObject("properties");
        criterionProps.set("status", stringEnum(List.of(CriterionStatus.values()).stream().map(CriterionStatus::jsonName).toList()));
        criterionProps.set("quotes", stringArray());
        criterionProps.putObject("reason").put("type", "string");
        required(criterion, "status", "quotes", "reason");
        closed(criterion);

        ObjectNode criteria = object();
        ObjectNode criteriaProps = criteria.putObject("properties");
        for (Criterion c : Criterion.values()) {
            criteriaProps.set(c.jsonName(), criterion.deepCopy());
        }
        required(criteria, List.of(Criterion.values()).stream().map(Criterion::jsonName).toArray(String[]::new));

        ObjectNode fields = object();
        ObjectNode fieldsProps = fields.putObject("properties");
        for (FieldDefinition field : catalog.fields()) {
            fieldsProps.set(field.id(), fieldSchema(catalog, field));
        }
        required(fields, catalog.fields().stream().map(FieldDefinition::id).toArray(String[]::new));

        ObjectNode candidate = object();
        ObjectNode candidateProps = candidate.putObject("properties");
        candidateProps.putObject("label").put("type", "string");
        candidateProps.putObject("identity_quote").put("type", "string");
        candidateProps.set("minimum_criteria", closed(criteria));
        candidateProps.set("fields", closed(fields));
        required(candidate, "label", "identity_quote", "minimum_criteria", "fields");

        ObjectNode assessment = object();
        ObjectNode assessmentProps = assessment.putObject("properties");
        assessmentProps.putObject("readable").put("type", "boolean");
        assessmentProps.putObject("note").put("type", "string");
        required(assessment, "readable", "note");

        ObjectNode root = object();
        ObjectNode rootProps = root.putObject("properties");
        rootProps.set("document_assessment", closed(assessment));
        rootProps.putObject("candidates").put("type", "array").set("items", closed(candidate));
        required(root, "document_assessment", "candidates");
        return closed(root);
    }

    private static ObjectNode fieldSchema(FieldCatalog catalog, FieldDefinition field) {
        ObjectNode schema = object().put("description", field.label() + ". See " + field.id() + " in the FIELD GUIDE.");
        ObjectNode props = schema.putObject("properties");
        props.set("status", stringEnum(List.copyOf(catalog.statuses().keySet())));
        props.set("value", nullable(valueSchema(field)));
        props.set("confidence", nullable(stringEnum(catalog.confidenceLevels())));
        props.set("quotes", stringArray());
        props.set("note", nullable(JSON.createObjectNode().put("type", "string")));
        required(schema, "status", "value", "confidence", "quotes", "note");
        return closed(schema);
    }

    /** The schema of one field's value, from its catalog type, options and limits only. */
    static ObjectNode valueSchema(FieldDefinition field) {
        List<String> codes = field.options().stream().map(FieldOption::code).toList();
        return switch (field.type()) {
            case STRING -> JSON.createObjectNode().put("type", "string");
            case INTEGER, NUMBER -> {
                ObjectNode s = JSON.createObjectNode().put("type", field.type().jsonName());
                if (field.validation().min() != null) s.put("minimum", field.validation().min().value());
                if (field.validation().max() != null) s.put("maximum", field.validation().max().value());
                yield s;
            }
            case DATE -> JSON.createObjectNode().put("type", "string").put("format", "date");
            case CODED -> stringEnum(codes);
            case CODED_MULTI -> {
                ObjectNode s = JSON.createObjectNode().put("type", "array");
                s.set("items", stringEnum(codes));
                yield s;
            }
            case STRING_LIST -> stringArray();
        };
    }

    // --- small schema helpers ---

    private static ObjectNode object() {
        return JSON.createObjectNode().put("type", "object");
    }

    private static ObjectNode closed(ObjectNode schema) {
        return schema.put("additionalProperties", false);
    }

    private static void required(ObjectNode schema, String... names) {
        ArrayNode required = schema.putArray("required");
        for (String n : names) required.add(n);
    }

    private static ObjectNode stringEnum(List<String> values) {
        ObjectNode s = JSON.createObjectNode().put("type", "string");
        ArrayNode e = s.putArray("enum");
        values.forEach(e::add);
        return s;
    }

    private static ObjectNode stringArray() {
        ObjectNode s = JSON.createObjectNode().put("type", "array");
        s.putObject("items").put("type", "string");
        return s;
    }

    /** {@code {"anyOf": [schema, {"type": "null"}]}}. */
    private static ObjectNode nullable(ObjectNode schema) {
        ObjectNode s = JSON.createObjectNode();
        s.putArray("anyOf").add(schema).addObject().put("type", "null");
        return s;
    }
}
