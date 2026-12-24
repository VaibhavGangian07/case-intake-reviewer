package com.caseintake.extraction;

import com.caseintake.catalog.CatalogSection;
import com.caseintake.catalog.FieldCatalog;
import com.caseintake.catalog.FieldDefinition;
import com.caseintake.catalog.FieldValidation;
import com.caseintake.catalog.ValueValidator;

import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The field guide in the system prompt, generated from the catalog: per section, every field's id, label, type,
 * the JSON form of its value, its options with labels, its validation rules and its guidance. Nothing here names
 * a field: a field added to the catalog appears in the guide as it is.
 */
public final class FieldGuide {

    private FieldGuide() {
    }

    public static String render(FieldCatalog catalog) {
        StringBuilder sb = new StringBuilder();
        for (CatalogSection section : catalog.sections()) {
            var fields = catalog.fields().stream().filter(f -> f.section().equals(section.id())).toList();
            if (fields.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append('\n');
            sb.append("## ").append(section.label()).append('\n');
            for (FieldDefinition f : fields) {
                sb.append(entry(f)).append('\n');
            }
        }
        return sb.toString().stripTrailing();
    }

    static String entry(FieldDefinition f) {
        StringBuilder sb = new StringBuilder()
                .append("- ").append(f.id()).append(" (").append(f.label()).append("). Type ")
                .append(f.type().jsonName()).append(": ").append(valueForm(f)).append('.');
        rules(f.validation()).ifPresent(r -> sb.append(' ').append(r));
        if (f.guidance() != null && !f.guidance().isBlank()) {
            sb.append(" Guidance: ").append(f.guidance().strip());
        }
        return sb.toString();
    }

    private static String valueForm(FieldDefinition f) {
        return switch (f.type()) {
            case STRING -> "a JSON string";
            case INTEGER -> "a JSON whole number";
            case NUMBER -> "a JSON number";
            case DATE -> "a JSON string YYYY-MM-DD";
            case CODED -> "exactly one of these codes as a JSON string: " + options(f);
            case CODED_MULTI -> "a JSON array of one or more of these codes: " + options(f)
                    + (f.hasOptionCode(ValueValidator.EXCLUSIVE_CODE)
                    ? "; the code " + ValueValidator.EXCLUSIVE_CODE + " stands alone" : "");
            case STRING_LIST -> "a JSON array of strings; an empty array when the document states there are none";
        };
    }

    private static String options(FieldDefinition f) {
        return f.options().stream().map(o -> o.code() + " (" + o.label() + ")").collect(Collectors.joining(", "));
    }

    private static Optional<String> rules(FieldValidation v) {
        StringBuilder sb = new StringBuilder();
        if (v.pattern() != null) sb.append("Must match the regular expression ").append(v.pattern().source()).append('.');
        if (v.min() != null) sb.append(sb.isEmpty() ? "" : " ").append("Minimum ").append(v.min().text()).append('.');
        if (v.max() != null) sb.append(sb.isEmpty() ? "" : " ").append("Maximum ").append(v.max().text()).append('.');
        return sb.isEmpty() ? Optional.empty() : Optional.of(sb.toString());
    }
}
