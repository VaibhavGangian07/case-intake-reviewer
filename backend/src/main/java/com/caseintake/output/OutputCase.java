package com.caseintake.output;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One case: one patient who had a reaction.
 *
 * @param caseIndex 0-based position of the case in the document's {@code cases}
 * @param label     short human label for the UI, e.g. "Mother"; optional
 * @param fields    keyed by catalog field id, in catalog order; every catalog field appears
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"case_index", "label", "fields"})
public record OutputCase(
        @JsonProperty("case_index") int caseIndex,
        String label,
        Map<String, FieldResult> fields) {

    public OutputCase {
        fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields)); // keeps the given order
    }
}
