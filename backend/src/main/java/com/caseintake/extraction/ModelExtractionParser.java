package com.caseintake.extraction;

import com.caseintake.extraction.ModelExtraction.Assessment;
import com.caseintake.extraction.ModelExtraction.Candidate;
import com.caseintake.extraction.ModelExtraction.CriterionClaim;
import com.caseintake.extraction.ModelExtraction.FieldClaim;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Parses the model's output text against the response schema's shape, strictly:
 * <ul>
 *   <li>Plain JSON only: no {@code NaN} or {@code Infinity}, no duplicate keys, nothing after the value, no
 *       Markdown fences.</li>
 *   <li>The document, candidate and criterion levels must be exactly the schema's shape; if not, the whole answer
 *       is unusable ({@link UnusableResponseException}). Without them there is no trustworthy case list.</li>
 *   <li>A single malformed field does not spoil the rest: it becomes a {@link FieldClaim#malformed} claim, which
 *       ends up {@code unknown} with a note.</li>
 * </ul>
 * Which fields must exist, and which statuses and values are allowed, is the catalog's business, not this class's.
 */
public final class ModelExtractionParser {

    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private ModelExtractionParser() {
    }

    public static ModelExtraction parse(String text) throws UnusableResponseException {
        JsonNode root;
        try {
            root = STRICT.readTree(text);
        } catch (IOException e) {
            throw new UnusableResponseException(List.of("not valid JSON: " + firstLine(e.getMessage())));
        }
        List<String> problems = new ArrayList<>();
        if (root == null || !root.isObject()) {
            throw new UnusableResponseException(List.of("the answer is not a JSON object"));
        }
        Assessment assessment = assessment(root.get("document_assessment"), problems);
        List<Candidate> candidates = new ArrayList<>();
        JsonNode list = root.get("candidates");
        if (list == null || !list.isArray()) {
            problems.add("candidates is missing or not an array");
        } else {
            for (int i = 0; i < list.size(); i++) {
                candidate(list.get(i), "candidates[" + i + "]", problems).ifPresent(candidates::add);
            }
        }
        if (!problems.isEmpty()) {
            throw new UnusableResponseException(problems);
        }
        return new ModelExtraction(assessment, candidates);
    }

    private static Assessment assessment(JsonNode node, List<String> problems) {
        if (node == null || !node.isObject() || !node.path("readable").isBoolean() || !node.path("note").isTextual()) {
            problems.add("document_assessment is missing or not {readable: boolean, note: string}");
            return null;
        }
        return new Assessment(node.get("readable").booleanValue(), node.get("note").textValue());
    }

    private static Optional<Candidate> candidate(JsonNode node, String path, List<String> problems) {
        if (node == null || !node.isObject()) {
            problems.add(path + " is not an object");
            return Optional.empty();
        }
        int before = problems.size();
        String label = text(node, "label", path, problems);
        String identity = text(node, "identity_quote", path, problems);
        Map<Criterion, CriterionClaim> criteria = new EnumMap<>(Criterion.class);
        JsonNode criteriaNode = node.get("minimum_criteria");
        if (criteriaNode == null || !criteriaNode.isObject()) {
            problems.add(path + ".minimum_criteria is missing or not an object");
        } else {
            for (Criterion c : Criterion.values()) {
                criterion(criteriaNode.get(c.jsonName()), path + ".minimum_criteria." + c.jsonName(), problems)
                        .ifPresent(claim -> criteria.put(c, claim));
            }
        }
        Map<String, FieldClaim> fields = new LinkedHashMap<>();
        JsonNode fieldsNode = node.get("fields");
        if (fieldsNode == null || !fieldsNode.isObject()) {
            problems.add(path + ".fields is missing or not an object");
        } else {
            for (Iterator<Map.Entry<String, JsonNode>> it = fieldsNode.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> e = it.next();
                fields.put(e.getKey(), field(e.getValue()));
            }
        }
        if (problems.size() > before) {
            return Optional.empty();
        }
        return Optional.of(new Candidate(label, identity, criteria, fields));
    }

    private static Optional<CriterionClaim> criterion(JsonNode node, String path, List<String> problems) {
        if (node == null || !node.isObject()) {
            problems.add(path + " is missing or not an object");
            return Optional.empty();
        }
        Optional<CriterionStatus> status = node.path("status").isTextual()
                ? CriterionStatus.fromJsonName(node.get("status").textValue()) : Optional.empty();
        if (status.isEmpty()) {
            problems.add(path + ".status is not present, absent or unclear");
        }
        Optional<List<String>> quotes = strings(node.get("quotes"));
        if (quotes.isEmpty()) {
            problems.add(path + ".quotes is not an array of strings");
        }
        if (!node.path("reason").isTextual()) {
            problems.add(path + ".reason is not a string");
        }
        if (status.isEmpty() || quotes.isEmpty() || !node.path("reason").isTextual()) {
            return Optional.empty();
        }
        return Optional.of(new CriterionClaim(status.get(), quotes.get(), node.get("reason").textValue()));
    }

    private static FieldClaim field(JsonNode node) {
        if (!node.isObject()) {
            return FieldClaim.malformed("the model's answer for this field is not an object");
        }
        for (String name : List.of("status", "value", "confidence", "quotes", "note")) {
            if (!node.has(name)) {
                return FieldClaim.malformed("the model's answer for this field has no " + name);
            }
        }
        if (!node.get("status").isTextual()) {
            return FieldClaim.malformed("the model's status for this field is not a string");
        }
        Optional<List<String>> quotes = strings(node.get("quotes"));
        if (quotes.isEmpty()) {
            return FieldClaim.malformed("the model's quotes for this field are not an array of strings");
        }
        JsonNode confidence = node.get("confidence");
        JsonNode note = node.get("note");
        if (!(confidence.isNull() || confidence.isTextual()) || !(note.isNull() || note.isTextual())) {
            return FieldClaim.malformed("the model's confidence or note for this field is not a string or null");
        }
        JsonNode value = node.get("value");
        return new FieldClaim(node.get("status").textValue(), value.isNull() ? null : value,
                confidence.isNull() ? null : confidence.textValue(), quotes.get(),
                note.isNull() ? null : note.textValue(), Optional.empty());
    }

    private static String text(JsonNode node, String name, String path, List<String> problems) {
        JsonNode n = node.get(name);
        if (n == null || !n.isTextual()) {
            problems.add(path + "." + name + " is missing or not a string");
            return null;
        }
        return n.textValue();
    }

    private static Optional<List<String>> strings(JsonNode node) {
        if (node == null || !node.isArray()) return Optional.empty();
        List<String> list = new ArrayList<>();
        for (JsonNode n : node) {
            if (!n.isTextual()) return Optional.empty();
            list.add(n.textValue());
        }
        return Optional.of(list);
    }

    private static String firstLine(String message) {
        if (message == null) return "unreadable";
        int nl = message.indexOf('\n');
        return nl < 0 ? message : message.substring(0, nl);
    }
}
