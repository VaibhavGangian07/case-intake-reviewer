package com.caseintake.extraction;

import java.util.Arrays;
import java.util.Optional;

/**
 * The four minimum criteria of a case, from the glossary. They are fixed by the domain, not by the catalog: a
 * catalog change cannot add or remove one. Their names are the response schema's keys.
 */
public enum Criterion {
    IDENTIFIABLE_PATIENT("identifiable_patient"),
    REPORTER("reporter"),
    SUSPECT_DRUG("suspect_drug"),
    ADVERSE_EVENT("adverse_event");

    private final String jsonName;

    Criterion(String jsonName) {
        this.jsonName = jsonName;
    }

    public String jsonName() {
        return jsonName;
    }

    public static Optional<Criterion> fromJsonName(String name) {
        return Arrays.stream(values()).filter(c -> c.jsonName.equals(name)).findFirst();
    }
}
