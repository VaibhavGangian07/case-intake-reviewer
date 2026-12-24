package com.caseintake.output;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checks a JSON tree against schema/extraction.schema.json, rule for rule: types, required properties,
 * {@code additionalProperties: false}, enums, {@code minimum} and {@code minItems}. Nothing more: the rules the
 * schema states only in prose are {@link OutputValidator}'s.
 *
 * <p>The schema is mirrored in code rather than interpreted at run time, so the application needs no JSON Schema
 * library. {@code OutputSchemaConformanceTest} holds this mirror to the real schema file with an independent
 * validator, on the supplied example and on every invalid case.
 *
 * <p>As in JSON Schema, {@code integer} means a number with no fractional part, so {@code 1.0} is an integer.
 */
public final class OutputSchemaValidator {

    private static final Set<String> ROOT = Set.of("document_id", "catalog_version", "model", "flags", "cases");
    private static final Set<String> CASE = Set.of("case_index", "label", "fields");
    private static final Set<String> FIELD = Set.of("status", "value", "confidence", "provenance", "note");
    private static final Set<String> PROVENANCE = Set.of("quote", "start", "end", "page");
    private static final Set<String> STATUSES = Set.of("extracted", "unknown", "conflict");
    private static final Set<String> CONFIDENCES = Set.of("high", "medium", "low");

    private OutputSchemaValidator() {
    }

    public static List<OutputViolation> validate(JsonNode root) {
        List<OutputViolation> v = new ArrayList<>();
        if (!object(root, "", v)) {
            return v;
        }
        required(root, "", v, "document_id", "catalog_version", "cases");
        closed(root, "", ROOT, v);
        string(root, "document_id", "", v);
        string(root, "catalog_version", "", v);
        string(root, "model", "", v);
        JsonNode flags = root.get("flags");
        if (flags != null && array(flags, "/flags", v)) {
            for (int i = 0; i < flags.size(); i++) {
                if (!flags.get(i).isTextual()) v.add(new OutputViolation("/flags/" + i, "must be a string"));
            }
        }
        JsonNode cases = root.get("cases");
        if (cases != null && array(cases, "/cases", v)) {
            for (int i = 0; i < cases.size(); i++) {
                validateCase(cases.get(i), "/cases/" + i, v);
            }
        }
        return v;
    }

    private static void validateCase(JsonNode c, String path, List<OutputViolation> v) {
        if (!object(c, path, v)) return;
        required(c, path, v, "case_index", "fields");
        closed(c, path, CASE, v);
        integer(c, "case_index", 0, path, v);
        string(c, "label", path, v);
        JsonNode fields = c.get("fields");
        if (fields != null && object(fields, path + "/fields", v)) {
            for (Iterator<Map.Entry<String, JsonNode>> it = fields.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> f = it.next();
                validateField(f.getValue(), path + "/fields/" + escape(f.getKey()), v);
            }
        }
    }

    private static void validateField(JsonNode f, String path, List<OutputViolation> v) {
        if (!object(f, path, v)) return;
        required(f, path, v, "status");
        closed(f, path, FIELD, v);
        oneOf(f, "status", STATUSES, path, v);
        oneOf(f, "confidence", CONFIDENCES, path, v);
        string(f, "note", path, v);
        JsonNode prov = f.get("provenance");
        if (prov != null && array(prov, path + "/provenance", v)) {
            if (prov.isEmpty()) v.add(new OutputViolation(path + "/provenance", "must have at least 1 item"));
            for (int i = 0; i < prov.size(); i++) {
                validateProvenance(prov.get(i), path + "/provenance/" + i, v);
            }
        }
        // "value" has no type in the schema: any JSON value is schema-valid.
    }

    private static void validateProvenance(JsonNode p, String path, List<OutputViolation> v) {
        if (!object(p, path, v)) return;
        required(p, path, v, "quote", "start", "end");
        closed(p, path, PROVENANCE, v);
        string(p, "quote", path, v);
        integer(p, "start", 0, path, v);
        integer(p, "end", 1, path, v);
        integer(p, "page", 1, path, v);
    }

    // --- the schema's keywords ---

    private static boolean object(JsonNode node, String path, List<OutputViolation> v) {
        if (node.isObject()) return true;
        v.add(new OutputViolation(path, "must be an object"));
        return false;
    }

    private static boolean array(JsonNode node, String path, List<OutputViolation> v) {
        if (node.isArray()) return true;
        v.add(new OutputViolation(path, "must be an array"));
        return false;
    }

    private static void required(JsonNode node, String path, List<OutputViolation> v, String... names) {
        for (String name : names) {
            if (!node.has(name)) v.add(new OutputViolation(path, "required property '" + name + "' is missing"));
        }
    }

    private static void closed(JsonNode node, String path, Set<String> allowed, List<OutputViolation> v) {
        node.fieldNames().forEachRemaining(name -> {
            if (!allowed.contains(name)) v.add(new OutputViolation(path, "property '" + name + "' is not allowed"));
        });
    }

    private static void string(JsonNode parent, String name, String path, List<OutputViolation> v) {
        JsonNode n = parent.get(name);
        if (n != null && !n.isTextual()) v.add(new OutputViolation(path + "/" + name, "must be a string"));
    }

    private static void integer(JsonNode parent, String name, long minimum, String path, List<OutputViolation> v) {
        JsonNode n = parent.get(name);
        if (n == null) return;
        if (!isInteger(n)) {
            v.add(new OutputViolation(path + "/" + name, "must be an integer"));
        } else if (n.decimalValue().compareTo(java.math.BigDecimal.valueOf(minimum)) < 0) {
            v.add(new OutputViolation(path + "/" + name, "must be at least " + minimum));
        }
    }

    private static void oneOf(JsonNode parent, String name, Set<String> allowed, String path, List<OutputViolation> v) {
        JsonNode n = parent.get(name);
        if (n != null && !(n.isTextual() && allowed.contains(n.textValue()))) {
            v.add(new OutputViolation(path + "/" + name, "must be one of " + allowed));
        }
    }

    private static boolean isInteger(JsonNode n) {
        if (n.isIntegralNumber()) return true;
        return n.isNumber() && Double.isFinite(n.doubleValue()) && n.decimalValue().stripTrailingZeros().scale() <= 0;
    }

    /** JSON Pointer escaping of a property name. */
    static String escape(String name) {
        return name.replace("~", "~0").replace("/", "~1");
    }
}
