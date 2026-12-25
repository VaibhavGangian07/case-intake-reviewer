package com.caseintake.duplicates;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.catalog.FieldType;
import com.caseintake.duplicates.CaseComparison.Agreement;
import com.caseintake.duplicates.CaseComparison.FieldComparison;
import com.caseintake.output.ExtractionOutput;
import com.caseintake.output.OutputCase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Finds documents that describe the same case: the same patient, the same suspect drug and the same reaction
 * (schema/duplicates.schema.json, GLOSSARY.md). Deterministic, from the extraction outputs alone; no model.
 *
 * <p>Two cases, in two different documents, are the same case when, comparing only values both extracted:
 * <ol>
 *   <li><b>same patient</b>: no field of the patient section differs, and at least two agree;</li>
 *   <li><b>same drug</b>: a text field of the drug section (its name) agrees, and no text or date field of the
 *       section differs, so a different drug or a different course of treatment rules it out;</li>
 *   <li><b>same reaction</b>: a field of the event section agrees, such as a shared reaction term;</li>
 *   <li><b>corroborated</b>: beyond age and sex, which many patients share, either three patient fields agree or a
 *       date of the drug or the event does.</li>
 * </ol>
 * Two patients who only share a drug and a reaction, or an age and sex as well, are therefore not duplicates:
 * initials or dates that differ rule them out, and without initials or a date there is not enough to say. A match
 * is {@code high} confidence with three patient fields and a date, {@code medium} with one of them. Nothing is merged
 * or removed: the outputs stay as they are, and the groups only point at them.
 */
public final class DuplicateDetector {

    public static final String FILE = "duplicates.json";

    public enum Confidence {
        HIGH, MEDIUM;

        public String jsonName() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** A case of a document; {@code number} counts from 1, as the UI and reasons show it. */
    public record CaseRef(String documentId, int caseIndex, String label) {
        public int number() {
            return caseIndex + 1;
        }

        @Override
        public String toString() {
            return documentId + " case " + number() + (label == null || label.isBlank() ? "" : " (" + label + ")");
        }
    }

    /** Two cases that describe the same case, why, and how every field compares. */
    public record Match(CaseRef first, CaseRef second, Confidence confidence, List<FieldComparison> fields,
                        String reason) {
    }

    /** Documents describing the same case, with the matches that connect them. */
    public record Group(List<String> documentIds, Confidence confidence, String reason, List<Match> matches) {
    }

    private DuplicateDetector() {
    }

    /** The sections the rules name that the catalog does not have; detection needs all three. */
    public static List<String> missingSections(FieldCatalog catalog, DuplicateRules rules) {
        Set<String> have = new TreeSet<>();
        catalog.sections().forEach(s -> have.add(s.id()));
        return List.of(rules.patientSection(), rules.drugSection(), rules.eventSection()).stream()
                .filter(s -> !have.contains(s)).distinct().toList();
    }

    /** The comparison of two cases, and whether they are the same case. */
    public static Optional<Match> match(FieldCatalog catalog, DuplicateRules rules,
                                        ExtractionOutput firstDoc, OutputCase first,
                                        ExtractionOutput secondDoc, OutputCase second) {
        List<FieldComparison> fields = CaseComparison.compare(catalog, first, second);
        List<FieldComparison> patient = in(fields, rules.patientSection());
        List<FieldComparison> drug = in(fields, rules.drugSection());
        List<FieldComparison> event = in(fields, rules.eventSection());

        long patientAgree = patient.stream().filter(c -> c.agreement().agrees()).count();
        boolean samePatient = none(patient, Agreement.DIFFERENT) && patientAgree >= 2;
        boolean sameDrug = drug.stream().anyMatch(c -> c.field().type() == FieldType.STRING && c.agreement().agrees())
                && drug.stream().noneMatch(c -> (c.field().type() == FieldType.STRING || c.field().type() == FieldType.DATE)
                        && c.agreement() == Agreement.DIFFERENT);
        boolean sameEvent = event.stream().anyMatch(c -> c.agreement().agrees());
        boolean dateAgrees = Stream.concat(drug.stream(), event.stream())
                .anyMatch(c -> c.field().type() == FieldType.DATE && c.agreement() == Agreement.SAME);
        boolean manyPatientFields = patientAgree >= 3;
        if (!samePatient || !sameDrug || !sameEvent || !(dateAgrees || manyPatientFields)) {
            return Optional.empty();
        }
        Confidence confidence = dateAgrees && manyPatientFields ? Confidence.HIGH : Confidence.MEDIUM;
        CaseRef a = new CaseRef(firstDoc.documentId(), first.caseIndex(), first.label());
        CaseRef b = new CaseRef(secondDoc.documentId(), second.caseIndex(), second.label());
        return Optional.of(new Match(a, b, confidence, fields, reason(a, b, first, patient, drug, event, fields)));
    }

    /** Every group of documents that describe the same case, in document id order. */
    public static List<Group> detect(FieldCatalog catalog, DuplicateRules rules, List<ExtractionOutput> outputs) {
        if (!missingSections(catalog, rules).isEmpty()) {
            return List.of();
        }
        List<ExtractionOutput> sorted = outputs.stream().sorted(Comparator.comparing(ExtractionOutput::documentId)).toList();
        List<Match> matches = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            for (int j = i + 1; j < sorted.size(); j++) {
                ExtractionOutput x = sorted.get(i);
                ExtractionOutput y = sorted.get(j);
                if (x.documentId().equals(y.documentId())) continue;
                for (OutputCase cx : x.cases()) {
                    for (OutputCase cy : y.cases()) {
                        match(catalog, rules, x, cx, y, cy).ifPresent(matches::add);
                    }
                }
            }
        }
        return group(matches);
    }

    /** Joins matches that share a document into one group (same case reported three times is one group). */
    private static List<Group> group(List<Match> matches) {
        // Union-find over document ids; a group's root is its smallest id.
        Map<String, String> parent = new HashMap<>();
        for (Match m : matches) {
            String a = root(parent, m.first().documentId());
            String b = root(parent, m.second().documentId());
            if (!a.equals(b)) {
                parent.put(a.compareTo(b) < 0 ? b : a, a.compareTo(b) < 0 ? a : b);
            }
        }
        Map<String, List<Match>> byRoot = new TreeMap<>();
        for (Match m : matches) {
            byRoot.computeIfAbsent(root(parent, m.first().documentId()), k -> new ArrayList<>()).add(m);
        }
        List<Group> groups = new ArrayList<>();
        for (List<Match> ms : byRoot.values()) {
            Set<String> ids = new TreeSet<>();
            ms.forEach(m -> {
                ids.add(m.first().documentId());
                ids.add(m.second().documentId());
            });
            Confidence confidence = ms.stream().anyMatch(m -> m.confidence() == Confidence.MEDIUM)
                    ? Confidence.MEDIUM : Confidence.HIGH;
            String reason = String.join(" ", ms.stream().map(Match::reason).toList());
            groups.add(new Group(List.copyOf(ids), confidence, reason, List.copyOf(ms)));
        }
        return groups;
    }

    private static String root(Map<String, String> parent, String id) {
        String at = id;
        while (parent.containsKey(at) && !parent.get(at).equals(at)) {
            at = parent.get(at);
        }
        return at;
    }

    /** {@code out/duplicates.json}, as schema/duplicates.schema.json defines it. */
    public static byte[] toJson(List<Group> groups) {
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        ArrayNode list = root.putArray("groups");
        for (Group g : groups) {
            ObjectNode node = list.addObject();
            g.documentIds().forEach(node.putArray("document_ids")::add);
            node.put("confidence", g.confidence().jsonName());
            node.put("reason", g.reason());
        }
        return com.caseintake.fixture.StableJson.write(root);
    }

    /** What makes a duplicates file break schema/duplicates.schema.json; empty when it fits. */
    public static List<String> problems(JsonNode root) {
        List<String> problems = new ArrayList<>();
        if (root == null || !root.isObject()) return List.of("is not a JSON object");
        root.fieldNames().forEachRemaining(n -> {
            if (!n.equals("groups")) problems.add("has a property '" + n + "' the schema does not allow");
        });
        JsonNode groups = root.get("groups");
        if (groups == null || !groups.isArray()) {
            problems.add("groups is missing or not a list");
            return problems;
        }
        for (int i = 0; i < groups.size(); i++) {
            JsonNode g = groups.get(i);
            String at = "groups[" + i + "]";
            if (!g.isObject()) {
                problems.add(at + " is not an object");
                continue;
            }
            JsonNode ids = g.get("document_ids");
            if (ids == null || !ids.isArray() || ids.size() < 2) {
                problems.add(at + ".document_ids must list at least two document ids");
            } else {
                for (JsonNode id : ids) {
                    if (!id.isTextual()) problems.add(at + ".document_ids holds a value that is not text");
                }
            }
            JsonNode c = g.get("confidence");
            if (c != null && !(c.isTextual() && Set.of("high", "medium", "low").contains(c.asText()))) {
                problems.add(at + ".confidence must be high, medium or low");
            }
            JsonNode r = g.get("reason");
            if (r != null && !r.isTextual()) problems.add(at + ".reason must be text");
        }
        return problems;
    }

    // --- reasons ---

    private static List<FieldComparison> in(List<FieldComparison> fields, String section) {
        return fields.stream().filter(c -> c.field().section().equals(section)).toList();
    }

    private static boolean none(List<FieldComparison> fields, Agreement agreement) {
        return fields.stream().noneMatch(c -> c.agreement() == agreement);
    }

    private static String reason(CaseRef a, CaseRef b, OutputCase first, List<FieldComparison> patient,
                                 List<FieldComparison> drug, List<FieldComparison> event, List<FieldComparison> all) {
        Predicate<FieldComparison> agrees = c -> c.agreement().agrees();
        String differ = String.join(", ", all.stream().filter(c -> c.agreement() == Agreement.DIFFERENT)
                .map(c -> c.field().label()).toList());
        return a + " and " + b + ": same patient (" + listed(patient, agrees, first) + "), same suspect drug ("
                + listed(drug, agrees, first) + "), same reaction (" + listed(event, agrees, first) + ")."
                + (differ.isEmpty() ? "" : " Different: " + differ + ".");
    }

    private static String listed(List<FieldComparison> fields, Predicate<FieldComparison> which, OutputCase first) {
        return String.join("; ", fields.stream().filter(which)
                .map(c -> c.field().label() + " " + CaseComparison.shown(c, first.fields().get(c.field().id())))
                .toList());
    }
}
