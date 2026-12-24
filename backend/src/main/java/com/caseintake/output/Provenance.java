package com.caseintake.output;

import com.caseintake.provenance.TextSpan;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * Where in the .txt a value comes from: the document's own text and its code-point offsets, end exclusive.
 *
 * @param page optional page number when the document has page markers; null (omitted) otherwise
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"quote", "start", "end", "page"})
public record Provenance(String quote, int start, int end, Integer page) {

    /** Provenance for a span the {@link com.caseintake.provenance.QuoteLocator} found. */
    public static Provenance of(TextSpan span) {
        return new Provenance(span.text(), span.start(), span.end(), null);
    }
}
