package com.caseintake.output;

import com.caseintake.provenance.TextSpan;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * One field of one case in the output ({@code definitions.fieldResult} in the schema). A null component is
 * absent from the JSON.
 *
 * <p>Use the factories: they produce only shapes the contract allows. {@link OutputValidator} checks the rest
 * (the value against the catalog, the provenance against the document).
 *
 * @param value      the value as JSON, typed by the catalog field; only for {@code extracted}
 * @param confidence only for {@code extracted}
 * @param provenance at least one span for {@code extracted}; optional for {@code conflict} (where the candidates
 *                   are); absent for {@code unknown}
 * @param note       free text; required for {@code conflict}, where it lists the candidate values
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"status", "value", "confidence", "provenance", "note"})
public record FieldResult(
        FieldStatus status,
        JsonNode value,
        Confidence confidence,
        List<Provenance> provenance,
        String note) {

    public FieldResult {
        provenance = provenance == null ? null : List.copyOf(provenance);
    }

    public static FieldResult extracted(JsonNode value, Confidence confidence, List<Provenance> provenance, String note) {
        return new FieldResult(FieldStatus.EXTRACTED, value, confidence, provenance, note);
    }

    /** An extracted value whose provenance is the spans found by the quote locator. */
    public static FieldResult extractedFromSpans(JsonNode value, Confidence confidence, List<TextSpan> spans, String note) {
        return extracted(value, confidence, spans.stream().map(Provenance::of).toList(), note);
    }

    public static FieldResult unknown(String note) {
        return new FieldResult(FieldStatus.UNKNOWN, null, null, null, note);
    }

    public static FieldResult conflict(String note, List<Provenance> provenance) {
        return new FieldResult(FieldStatus.CONFLICT, null, null, provenance == null || provenance.isEmpty() ? null : provenance, note);
    }
}
