package com.caseintake.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Checks a field value against the catalog with exactly the rules of the supplied checker
 * ({@code tools/check.py}, {@code Catalog.validate}). A value it rejects scores as wrong there, and one it
 * accepts must not be rejected here; {@code CheckerParityTest} holds both to that.
 *
 * <p>Values are Jackson {@link JsonNode}s, not Java objects, because the checker reasons about JSON types:
 * {@code true} is not a number, {@code "54"} is not an integer, {@code 54.0} is a float that counts as an
 * integer. Numbers are compared as exact {@link BigDecimal}s of what Python would hold: a JSON integer stays
 * exact and any other number is the nearest binary double, as {@code json.loads} gives.
 *
 * <p>Dates: like the checker, only the format is checked, with its own regex
 * {@code ^\d{4}-\d{2}-\d{2}$}. So {@code 2026-02-30}, a date with full-width digits, or one followed by a
 * single newline is accepted, because the checker accepts them.
 */
public final class ValueValidator {

    /** The checker's ISO_DATE regex, matched with the same Python semantics as catalog patterns. */
    private static final PythonPattern ISO_DATE = PythonPattern.compile("^\\d{4}-\\d{2}-\\d{2}$");

    /** The option code that may only stand alone in a coded_multi value, as the checker enforces. */
    public static final String EXCLUSIVE_CODE = "none";

    private ValueValidator() {
    }

    /** Validates the value of the field with this id; an id the catalog does not define is itself a problem. */
    public static Optional<String> validate(FieldCatalog catalog, String fieldId, JsonNode value) {
        return catalog.field(fieldId)
                .map(field -> validate(field, value))
                .orElse(Optional.of("field id not in catalog"));
    }

    /** Returns why the value violates the field's catalog rules, or empty when it is valid. */
    public static Optional<String> validate(FieldDefinition field, JsonNode value) {
        JsonNode v = value == null ? JsonNodeFactory.instance.nullNode() : value;
        return Optional.ofNullable(switch (field.type()) {
            case STRING -> validateString(field, v);
            case INTEGER, NUMBER -> validateNumber(field, v);
            case DATE -> v.isTextual() && ISO_DATE.matches(v.textValue()) ? null : "ISO date YYYY-MM-DD expected";
            case CODED -> v.isTextual() && field.hasOptionCode(v.textValue()) ? null : "not an option code: " + v;
            case CODED_MULTI -> validateCodedMulti(field, v);
            case STRING_LIST -> isListOfStrings(v) ? null : "list of strings expected";
        });
    }

    /**
     * Returns the value in its canonical form. The only conversion: an integer field's value written as an
     * integral float ({@code 54.0}, {@code 1e2}) becomes the integer ({@code 54}, {@code 100}), which loses
     * nothing. Every other value is returned unchanged. Call only with a value that {@link #validate} accepts.
     */
    public static JsonNode normalize(FieldDefinition field, JsonNode value) {
        if (field.type() != FieldType.INTEGER || value == null || value.isIntegralNumber() || !value.isNumber()) {
            return value;
        }
        BigInteger integer = exact(value).toBigIntegerExact(); // validate() has already proved it is integral
        if (integer.bitLength() < Integer.SIZE) return JsonNodeFactory.instance.numberNode(integer.intValue());
        if (integer.bitLength() < Long.SIZE) return JsonNodeFactory.instance.numberNode(integer.longValue());
        return JsonNodeFactory.instance.numberNode(integer);
    }

    private static String validateString(FieldDefinition field, JsonNode v) {
        if (!v.isTextual()) {
            return "string expected";
        }
        PythonPattern pattern = field.validation().pattern();
        if (pattern != null && !pattern.matches(v.textValue())) {
            return "does not match pattern " + pattern.source();
        }
        return null;
    }

    /** Mirrors the checker's order: number type, finiteness, integrality, then min and max. */
    private static String validateNumber(FieldDefinition field, JsonNode v) {
        if (!v.isNumber()) {
            return "number expected"; // booleans are not numbers in JSON, unlike in Python, so no extra check
        }
        if (!v.isIntegralNumber() && !Double.isFinite(v.doubleValue())) {
            return "finite number expected";
        }
        if (v.isIntegralNumber() && Double.isInfinite(v.bigIntegerValue().doubleValue())) {
            // The checker crashes on an integer too large for a float (math.isfinite overflows); reject it.
            return "finite number expected";
        }
        BigDecimal exact = exact(v);
        if (field.type() == FieldType.INTEGER && !isIntegerForPython(v, exact)) {
            return "integer expected";
        }
        FieldValidation.Limit min = field.validation().min();
        if (min != null && exact.compareTo(min.value()) < 0) {
            return "below min " + min.text();
        }
        FieldValidation.Limit max = field.validation().max();
        if (max != null && exact.compareTo(max.value()) > 0) {
            return "above max " + max.text();
        }
        return null;
    }

    /**
     * The checker's test is {@code float(value) == int(value)}. For a float it means "has no fraction". For a
     * JSON integer it means "the nearest double is exactly that integer", so 2**53+1 is rejected.
     */
    private static boolean isIntegerForPython(JsonNode v, BigDecimal exact) {
        if (v.isIntegralNumber()) {
            return new BigDecimal(v.bigIntegerValue().doubleValue()).compareTo(exact) == 0;
        }
        return exact.stripTrailingZeros().scale() <= 0;
    }

    private static String validateCodedMulti(FieldDefinition field, JsonNode v) {
        if (!v.isArray() || v.isEmpty()) {
            return "non-empty list of option codes expected";
        }
        List<String> bad = new ArrayList<>();
        boolean hasExclusive = false;
        for (JsonNode item : v) {
            if (!item.isTextual() || !field.hasOptionCode(item.textValue())) {
                bad.add(item.toString());
            } else if (item.textValue().equals(EXCLUSIVE_CODE)) {
                hasExclusive = true;
            }
        }
        if (!bad.isEmpty()) {
            return "not option codes: " + bad;
        }
        if (hasExclusive && v.size() > 1) {
            return "'" + EXCLUSIVE_CODE + "' must stand alone";
        }
        return null;
    }

    private static boolean isListOfStrings(JsonNode v) {
        if (!v.isArray()) return false;
        for (JsonNode item : v) {
            if (!item.isTextual()) return false;
        }
        return true;
    }

    /**
     * The exact numeric value Python holds after {@code json.loads}: integers exactly, every other number as
     * the nearest double, expanded exactly. Used for values and for catalog limits alike.
     */
    static BigDecimal exact(JsonNode number) {
        if (number.isIntegralNumber()) {
            return new BigDecimal(number.bigIntegerValue());
        }
        return new BigDecimal(number.doubleValue());
    }
}
