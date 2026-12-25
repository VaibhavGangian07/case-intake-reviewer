package com.caseintake.duplicates;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.catalog.FieldDefinition;
import com.caseintake.output.FieldResult;
import com.caseintake.output.FieldStatus;
import com.caseintake.output.OutputCase;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.StreamSupport;

/**
 * Two cases compared field by field, for every catalog field, by the field's catalog type. Only values both cases
 * extracted are compared: {@code unknown} and {@code conflict} say nothing either way, so they never count as a match
 * or as a difference.
 */
public final class CaseComparison {

    /** How the two cases' values of one field relate. */
    public enum Agreement {
        /** Both extracted, and the values are the same once normalised. */
        SAME,
        /** Both extracted lists, sharing some items but not all. */
        OVERLAP,
        /** Both extracted, and the values differ. */
        DIFFERENT,
        /** Only the first case extracted a value. */
        ONLY_FIRST,
        /** Only the second case extracted a value. */
        ONLY_SECOND,
        /** Neither case extracted a value. */
        NEITHER;

        /** The values agree, wholly or in part. */
        public boolean agrees() {
            return this == SAME || this == OVERLAP;
        }
    }

    /**
     * @param shared for lists, the items both values contain (normalised); empty otherwise
     */
    public record FieldComparison(FieldDefinition field, Agreement agreement, List<String> shared) {
    }

    private CaseComparison() {
    }

    /** Every catalog field, in catalog order. A field a case does not have counts as not extracted. */
    public static List<FieldComparison> compare(FieldCatalog catalog, OutputCase first, OutputCase second) {
        List<FieldComparison> result = new ArrayList<>();
        for (FieldDefinition field : catalog.fields()) {
            result.add(compare(field, first.fields().get(field.id()), second.fields().get(field.id())));
        }
        return result;
    }

    static FieldComparison compare(FieldDefinition field, FieldResult a, FieldResult b) {
        boolean hasA = extracted(a);
        boolean hasB = extracted(b);
        if (!hasA || !hasB) {
            Agreement agreement = hasA ? Agreement.ONLY_FIRST : hasB ? Agreement.ONLY_SECOND : Agreement.NEITHER;
            return new FieldComparison(field, agreement, List.of());
        }
        JsonNode x = a.value();
        JsonNode y = b.value();
        return switch (field.type()) {
            case STRING -> same(field, text(x).equals(text(y)));
            case INTEGER, NUMBER -> same(field, x.isNumber() && y.isNumber() && x.decimalValue().compareTo(y.decimalValue()) == 0
                    || !x.isNumber() && !y.isNumber() && x.asText().equals(y.asText()));
            case DATE, CODED -> same(field, x.asText().equals(y.asText()));
            case CODED_MULTI -> sets(field, items(x, s -> s), items(y, s -> s));
            case STRING_LIST -> sets(field, items(x, CaseComparison::term), items(y, CaseComparison::term));
        };
    }

    private static boolean extracted(FieldResult r) {
        return r != null && r.status() == FieldStatus.EXTRACTED && r.value() != null && !r.value().isNull();
    }

    private static FieldComparison same(FieldDefinition field, boolean same) {
        return new FieldComparison(field, same ? Agreement.SAME : Agreement.DIFFERENT, List.of());
    }

    private static FieldComparison sets(FieldDefinition field, Set<String> a, Set<String> b) {
        Set<String> shared = new TreeSet<>(a);
        shared.retainAll(b);
        Agreement agreement = a.equals(b) ? Agreement.SAME : shared.isEmpty() ? Agreement.DIFFERENT : Agreement.OVERLAP;
        return new FieldComparison(field, agreement, List.copyOf(shared));
    }

    private static Set<String> items(JsonNode list, java.util.function.UnaryOperator<String> normalise) {
        Set<String> out = new TreeSet<>();
        if (list.isArray()) {
            StreamSupport.stream(list.spliterator(), false).map(JsonNode::asText).map(normalise)
                    .filter(s -> !s.isEmpty()).forEach(out::add);
        }
        return out;
    }

    /** A name or code as text: case, spaces and punctuation ignored, so "E.W." and "EW" are the same initials. */
    static String text(JsonNode value) {
        return value.asText().toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    /**
     * A list item such as a reaction term, compared as the checker compares them: case, hyphens, word order and
     * British or American spelling (ae, oe) ignored, so "Rash maculo-papular" is "maculopapular rash".
     */
    static String term(String item) {
        String s = item.toLowerCase(Locale.ROOT).replace("ae", "e").replace("oe", "e").replace("-", "");
        String[] words = s.replaceAll("[^\\p{L}\\p{N}]+", " ").trim().split(" ");
        Arrays.sort(words);
        return String.join(" ", words).trim();
    }

    /** For a field the two cases agree on: the value as a reviewer reads it (shared items for lists). */
    static String shown(FieldComparison c, FieldResult first) {
        if (!c.shared().isEmpty() || first == null || first.value() == null) {
            return String.join(", ", c.shared());
        }
        JsonNode v = first.value();
        if (v.isArray()) {
            return v.isEmpty() ? "none"
                    : String.join(", ", StreamSupport.stream(v.spliterator(), false).map(JsonNode::asText).toList());
        }
        return v.isNumber() ? new BigDecimal(v.asText()).stripTrailingZeros().toPlainString() : v.asText();
    }
}
