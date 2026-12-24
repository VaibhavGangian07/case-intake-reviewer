package com.caseintake.output;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;

/**
 * The content of one {@code out/<DOCUMENT_ID>.json}, exactly the properties schema/extraction.schema.json
 * allows. Processing metadata (hashes, fixture references, catalog fingerprints) is not part of it: that goes in
 * {@code out-meta/}, as agreed, so this file stays what the checker and the reviewers read.
 *
 * @param model provider and model as {@code provider/model}; null (omitted) when no model was called, e.g. for an
 *              unsupported format
 * @param flags document-level observations; never null, written as {@code []} when empty
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"document_id", "catalog_version", "model", "flags", "cases"})
public record ExtractionOutput(
        @JsonProperty("document_id") String documentId,
        @JsonProperty("catalog_version") String catalogVersion,
        String model,
        List<String> flags,
        List<OutputCase> cases) {

    public ExtractionOutput {
        flags = flags == null ? List.of() : List.copyOf(flags);
        cases = cases == null ? List.of() : List.copyOf(cases);
    }
}
