package com.caseintake.catalog;

import java.util.Arrays;
import java.util.Optional;

/** The value types a catalog field can have. The brief fixes this set; new fields reuse these types. */
public enum FieldType {
    STRING("string"),
    INTEGER("integer"),
    NUMBER("number"),
    DATE("date"),
    CODED("coded"),
    CODED_MULTI("coded_multi"),
    STRING_LIST("string_list");

    private final String jsonName;

    FieldType(String jsonName) {
        this.jsonName = jsonName;
    }

    /** The name used in field_catalog.json, e.g. {@code coded_multi}. */
    public String jsonName() {
        return jsonName;
    }

    public boolean isNumeric() {
        return this == INTEGER || this == NUMBER;
    }

    /** Whether the field's values are option codes, so the field must define options. */
    public boolean hasOptions() {
        return this == CODED || this == CODED_MULTI;
    }

    public static Optional<FieldType> fromJsonName(String name) {
        return Arrays.stream(values()).filter(t -> t.jsonName.equals(name)).findFirst();
    }
}
