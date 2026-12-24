package com.caseintake.output;

import com.fasterxml.jackson.annotation.JsonValue;

/** Confidence of an extracted value. The names are fixed by schema/extraction.schema.json. */
public enum Confidence {
    HIGH("high"),
    MEDIUM("medium"),
    LOW("low");

    private final String jsonName;

    Confidence(String jsonName) {
        this.jsonName = jsonName;
    }

    @JsonValue
    public String jsonName() {
        return jsonName;
    }
}
