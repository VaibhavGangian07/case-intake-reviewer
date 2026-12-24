package com.caseintake.catalog;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.PatternSyntaxException;

/**
 * Reads field_catalog.json into a {@link FieldCatalog} and checks the structure the rest of the system relies
 * on. Every problem is collected, and any problem rejects the whole catalog: a rule silently ignored here would
 * make the pipeline accept values the catalog forbids.
 *
 * <p>The checks are about the catalog's shape, never about particular field ids, so a new field of an existing
 * type loads with no code change.
 */
public final class CatalogLoader {

    /** The validation keys the brief allows. */
    static final Set<String> VALIDATION_KEYS = Set.of("pattern", "min", "max");
    /** Fixed by schema/extraction.schema.json, so the catalog must define exactly these. */
    static final List<String> OUTPUT_STATUSES = List.of("extracted", "unknown", "conflict");
    static final List<String> OUTPUT_CONFIDENCE_LEVELS = List.of("high", "medium", "low");

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION) // a repeated key is an authoring error
            .build();

    private CatalogLoader() {
    }

    public static FieldCatalog load(Path path) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(path);
        } catch (IOException e) {
            throw new CatalogException(path.toString(), "cannot read file (" + e + ")", e);
        }
        return parse(bytes, path.toString());
    }

    /** Parses catalog JSON; {@code source} names it in error messages. */
    public static FieldCatalog parse(byte[] json, String source) {
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (JsonProcessingException e) {
            throw new CatalogException(source, "not valid JSON (" + e.getOriginalMessage() + ")", e);
        } catch (IOException e) {
            throw new CatalogException(source, "cannot parse (" + e + ")", e);
        }
        List<String> problems = new ArrayList<>();
        FieldCatalog catalog = read(root, problems);
        if (!problems.isEmpty()) {
            throw new CatalogException(source, problems);
        }
        return catalog;
    }

    private static FieldCatalog read(JsonNode root, List<String> problems) {
        if (root == null || !root.isObject()) {
            problems.add("the catalog must be a JSON object");
            return null;
        }
        String version = requiredText(root, "catalog_version", "catalog", problems);
        String description = optionalText(root, "description", "catalog", problems);

        Map<String, String> statuses = new LinkedHashMap<>();
        JsonNode statusNode = root.get("statuses");
        if (statusNode == null || !statusNode.isObject()) {
            problems.add("statuses: an object is required");
        } else {
            statusNode.properties().forEach(e -> statuses.put(e.getKey(), e.getValue().asText()));
            if (!statuses.keySet().equals(Set.copyOf(OUTPUT_STATUSES))) {
                problems.add("statuses: must be exactly " + OUTPUT_STATUSES + " (fixed by the output schema), found "
                        + statuses.keySet());
            }
        }

        List<String> confidence = textArray(root, "confidence_levels", problems);
        if (!Set.copyOf(confidence).equals(Set.copyOf(OUTPUT_CONFIDENCE_LEVELS)) || confidence.size() != 3) {
            problems.add("confidence_levels: must be exactly " + OUTPUT_CONFIDENCE_LEVELS
                    + " (fixed by the output schema), found " + confidence);
        }

        List<CatalogSection> sections = readSections(root, problems);
        Set<String> sectionIds = new HashSet<>();
        sections.forEach(s -> sectionIds.add(s.id()));

        List<FieldDefinition> fields = new ArrayList<>();
        JsonNode fieldsNode = root.get("fields");
        if (fieldsNode == null || !fieldsNode.isArray() || fieldsNode.isEmpty()) {
            problems.add("fields: a non-empty array is required");
        } else {
            Set<String> ids = new HashSet<>();
            int index = 0;
            for (JsonNode fieldNode : fieldsNode) {
                readField(fieldNode, index++, sectionIds, problems).ifPresent(f -> {
                    if (!ids.add(f.id())) {
                        problems.add("field " + f.id() + ": duplicate id");
                    }
                    fields.add(f);
                });
            }
        }
        return new FieldCatalog(version, description, statuses, confidence, sections, fields);
    }

    private static List<CatalogSection> readSections(JsonNode root, List<String> problems) {
        List<CatalogSection> sections = new ArrayList<>();
        JsonNode node = root.get("sections");
        if (node == null || !node.isArray()) {
            problems.add("sections: an array is required");
            return sections;
        }
        Set<String> ids = new HashSet<>();
        for (JsonNode s : node) {
            String id = requiredText(s, "id", "section", problems);
            String label = requiredText(s, "label", "section " + id, problems);
            if (id != null && !ids.add(id)) {
                problems.add("section " + id + ": duplicate id");
            }
            sections.add(new CatalogSection(id, label));
        }
        return sections;
    }

    private static Optional<FieldDefinition> readField(JsonNode node, int index, Set<String> sectionIds,
                                                       List<String> problems) {
        if (!node.isObject()) {
            problems.add("fields[" + index + "]: must be an object");
            return Optional.empty();
        }
        String id = requiredText(node, "id", "fields[" + index + "]", problems);
        String where = "field " + (id != null ? id : "fields[" + index + "]");
        String label = requiredText(node, "label", where, problems);
        String section = requiredText(node, "section", where, problems);
        if (section != null && !sectionIds.contains(section)) {
            problems.add(where + ": section '" + section + "' is not defined in sections");
        }
        String guidance = optionalText(node, "guidance", where, problems);

        String typeName = requiredText(node, "type", where, problems);
        Optional<FieldType> type = typeName == null ? Optional.empty() : FieldType.fromJsonName(typeName);
        if (typeName != null && type.isEmpty()) {
            problems.add(where + ": unknown type '" + typeName + "'");
        }
        if (id == null || type.isEmpty()) {
            return Optional.empty();
        }
        List<FieldOption> options = readOptions(node, type.get(), where, problems);
        FieldValidation validation = readValidation(node.get("validation"), type.get(), where, problems);
        return Optional.of(new FieldDefinition(id, label, section, type.get(), options, validation, guidance));
    }

    private static List<FieldOption> readOptions(JsonNode field, FieldType type, String where, List<String> problems) {
        List<FieldOption> options = new ArrayList<>();
        JsonNode node = field.get("options");
        if (!type.hasOptions()) {
            if (node != null) {
                problems.add(where + ": options are only allowed on coded and coded_multi fields");
            }
            return options;
        }
        if (node == null || !node.isArray() || node.isEmpty()) {
            problems.add(where + ": a " + type.jsonName() + " field needs a non-empty options array");
            return options;
        }
        Set<String> codes = new HashSet<>();
        for (JsonNode o : node) {
            String code = requiredText(o, "code", where + " option", problems);
            String label = requiredText(o, "label", where + " option " + code, problems);
            if (code != null && !codes.add(code)) {
                problems.add(where + ": duplicate option code '" + code + "'");
            }
            options.add(new FieldOption(code, label));
        }
        return options;
    }

    private static FieldValidation readValidation(JsonNode node, FieldType type, String where, List<String> problems) {
        if (node == null) {
            return FieldValidation.NONE;
        }
        if (!node.isObject()) {
            problems.add(where + ": validation must be an object");
            return FieldValidation.NONE;
        }
        for (Iterator<String> keys = node.fieldNames(); keys.hasNext(); ) {
            String key = keys.next();
            if (!VALIDATION_KEYS.contains(key)) {
                problems.add(where + ": unknown validation key '" + key + "' (allowed: pattern, min, max)");
            }
        }
        PythonPattern pattern = null;
        JsonNode p = node.get("pattern");
        if (p != null) {
            if (type != FieldType.STRING) {
                problems.add(where + ": pattern is only allowed on string fields");
            } else if (!p.isTextual()) {
                problems.add(where + ": pattern must be a string");
            } else {
                try {
                    pattern = PythonPattern.compile(p.textValue());
                } catch (PatternSyntaxException e) {
                    problems.add(where + ": pattern cannot be compiled (" + e.getDescription() + ")");
                }
            }
        }
        FieldValidation.Limit min = readLimit(node, "min", type, where, problems);
        FieldValidation.Limit max = readLimit(node, "max", type, where, problems);
        if (min != null && max != null && min.value().compareTo(max.value()) > 0) {
            problems.add(where + ": min " + min.text() + " is greater than max " + max.text());
        }
        return new FieldValidation(pattern, min, max);
    }

    private static FieldValidation.Limit readLimit(JsonNode validation, String key, FieldType type, String where,
                                                   List<String> problems) {
        JsonNode n = validation.get(key);
        if (n == null) {
            return null;
        }
        if (!type.isNumeric()) {
            problems.add(where + ": " + key + " is only allowed on integer and number fields");
            return null;
        }
        if (!n.isNumber() || (!n.isIntegralNumber() && !Double.isFinite(n.doubleValue()))) {
            problems.add(where + ": " + key + " must be a finite number");
            return null;
        }
        return new FieldValidation.Limit(ValueValidator.exact(n), n.asText());
    }

    private static String requiredText(JsonNode node, String key, String where, List<String> problems) {
        JsonNode v = node == null ? null : node.get(key);
        if (v == null || !v.isTextual() || v.textValue().isBlank()) {
            problems.add(where + ": " + key + " must be a non-empty string");
            return null;
        }
        return v.textValue();
    }

    private static String optionalText(JsonNode node, String key, String where, List<String> problems) {
        JsonNode v = node.get(key);
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isTextual()) {
            problems.add(where + ": " + key + " must be a string");
            return null;
        }
        return v.textValue();
    }

    private static List<String> textArray(JsonNode root, String key, List<String> problems) {
        List<String> values = new ArrayList<>();
        JsonNode node = root.get(key);
        if (node == null || !node.isArray()) {
            problems.add(key + ": an array of strings is required");
            return values;
        }
        for (JsonNode v : node) {
            if (!v.isTextual()) {
                problems.add(key + ": every item must be a string");
            } else {
                values.add(v.textValue());
            }
        }
        return values;
    }
}
