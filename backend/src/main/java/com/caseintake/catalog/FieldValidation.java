package com.caseintake.catalog;

import java.math.BigDecimal;

/**
 * A field's {@code validation} block. Each part is null when the catalog does not set it.
 *
 * @param pattern regular expression for string fields, with Python {@code re.match} semantics
 * @param min     inclusive lower limit for integer and number fields
 * @param max     inclusive upper limit for integer and number fields
 */
public record FieldValidation(PythonPattern pattern, Limit min, Limit max) {

    public static final FieldValidation NONE = new FieldValidation(null, null, null);

    /**
     * A numeric limit: its exact value for comparisons, and its text as written in the catalog for messages.
     * The value follows Python's reading of the JSON: an integer stays exact, a decimal is a binary double.
     */
    public record Limit(BigDecimal value, String text) {
    }
}
