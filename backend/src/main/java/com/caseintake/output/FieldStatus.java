package com.caseintake.output;

import com.fasterxml.jackson.annotation.JsonValue;

/** A field's status in the output. The names are fixed by schema/extraction.schema.json. */
public enum FieldStatus {
    /** A value was found: value, confidence and provenance are required. */
    EXTRACTED("extracted"),
    /** The document does not state it, or it could not be determined: no value. */
    UNKNOWN("unknown"),
    /** The document states incompatible values: no value, the candidates go in the note. */
    CONFLICT("conflict");

    private final String jsonName;

    FieldStatus(String jsonName) {
        this.jsonName = jsonName;
    }

    @JsonValue
    public String jsonName() {
        return jsonName;
    }
}
