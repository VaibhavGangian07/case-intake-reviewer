package com.caseintake.extraction;

import java.util.Arrays;
import java.util.Optional;

/** The model's verdict on one minimum criterion. Java still checks the evidence for {@code present}. */
public enum CriterionStatus {
    PRESENT("present"),
    ABSENT("absent"),
    UNCLEAR("unclear");

    private final String jsonName;

    CriterionStatus(String jsonName) {
        this.jsonName = jsonName;
    }

    public String jsonName() {
        return jsonName;
    }

    public static Optional<CriterionStatus> fromJsonName(String name) {
        return Arrays.stream(values()).filter(s -> s.jsonName.equals(name)).findFirst();
    }
}
