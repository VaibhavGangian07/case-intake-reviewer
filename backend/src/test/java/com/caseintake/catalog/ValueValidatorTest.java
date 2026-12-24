package com.caseintake.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.LongNode;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Per-type behaviour, readable on its own. Exact agreement with check.py is CheckerParityTest's job. */
class ValueValidatorTest {

    private static final FieldValidation NONE = FieldValidation.NONE;

    @Nested
    class Strings {
        final FieldDefinition plain = field(FieldType.STRING, NONE);
        final FieldDefinition initials = field(FieldType.STRING,
                new FieldValidation(PythonPattern.compile("^[A-Z]{1,4}$"), null, null));

        @Test
        void acceptsAnyStringWithoutPattern() {
            assertValid(plain, "\"anything\"", "\"\"");
        }

        @Test
        void rejectsNonStrings() {
            assertInvalid(plain, "string expected", "5", "true", "null", "[\"a\"]", "{}");
        }

        @Test
        void appliesPatternWithPythonMatchSemantics() {
            assertValid(initials, "\"MK\"", "\"MK\\n\"");
            assertInvalid(initials, "does not match pattern ^[A-Z]{1,4}$", "\"M.K.\"", "\"mk\"", "\"MKABC\"", "\"MK\\r\\n\"");
        }
    }

    @Nested
    class Numbers {
        final FieldDefinition age = field(FieldType.INTEGER, limits("0", "120"));
        final FieldDefinition dose = field(FieldType.NUMBER, limits("0", null));

        @Test
        void integerAcceptsIntegralValuesWithinInclusiveLimits() {
            assertValid(age, "0", "54", "120", "54.0", "1e2", "-0.0");
        }

        @Test
        void integerRejectsFractionsAndOutOfRange() {
            assertInvalid(age, "integer expected", "54.5");
            assertInvalid(age, "below min 0", "-1");
            assertInvalid(age, "above max 120", "121");
        }

        @Test
        void numbersMustBeJsonNumbers() {
            assertInvalid(age, "number expected", "\"54\"", "true", "null", "[54]");
            assertInvalid(dose, "number expected", "\"500\"", "false");
        }

        @Test
        void numberAcceptsFractions() {
            assertValid(dose, "500", "0.25", "0", "1e-7");
            assertInvalid(dose, "below min 0", "-0.5");
        }

        @Test
        void integerTooLargeForAFloatIsRejectedAsTheCheckerDoes() {
            FieldDefinition unbounded = field(FieldType.INTEGER, NONE);
            assertValid(unbounded, "9007199254740992");
            assertInvalid(unbounded, "integer expected", "9007199254740993");
        }
    }

    @Nested
    class Dates {
        final FieldDefinition date = field(FieldType.DATE, NONE);

        @Test
        void checksTheFormatOnlyLikeTheChecker() {
            assertValid(date, "\"2026-03-02\"", "\"2026-02-30\"", "\"2026-03-02\\n\"");
            assertInvalid(date, "ISO date YYYY-MM-DD expected",
                    "\"2026-3-2\"", "\"02/03/2026\"", "\"2026-03-02T00:00\"", "20260302", "null");
        }
    }

    @Nested
    class Codes {
        final FieldDefinition sex = field(FieldType.CODED, NONE, "male", "female");
        final FieldDefinition seriousness = field(FieldType.CODED_MULTI, NONE, "death", "hospitalization", "none");

        @Test
        void codedAcceptsExactlyAnOptionCode() {
            assertValid(sex, "\"female\"");
            assertInvalid(sex, "not an option code", "\"Female\"", "\"other\"", "\"\"", "[\"male\"]", "null");
        }

        @Test
        void codedMultiNeedsANonEmptyListOfCodes() {
            assertValid(seriousness, "[\"death\"]", "[\"death\",\"hospitalization\"]", "[\"death\",\"death\"]");
            assertInvalid(seriousness, "non-empty list of option codes expected", "[]", "\"death\"", "null");
            assertInvalid(seriousness, "not option codes", "[\"Death\"]", "[null]", "[\"death\",\"other\"]");
        }

        @Test
        void noneMustStandAlone() {
            assertValid(seriousness, "[\"none\"]");
            assertInvalid(seriousness, "'none' must stand alone", "[\"none\",\"death\"]", "[\"none\",\"none\"]");
        }
    }

    @Nested
    class StringLists {
        final FieldDefinition terms = field(FieldType.STRING_LIST, NONE);

        @Test
        void acceptsListsOfStringsIncludingEmpty() {
            assertValid(terms, "[]", "[\"rash\"]", "[\"\"]");
            assertInvalid(terms, "list of strings expected", "[\"rash\",5]", "\"rash\"", "null");
        }
    }

    @Test
    void javaNullIsTreatedAsJsonNull() {
        assertThat(ValueValidator.validate(field(FieldType.STRING, NONE), null)).contains("string expected");
    }

    @Test
    void unknownFieldIdIsAProblem() {
        FieldCatalog catalog = CatalogLoader.load(TestFiles.suppliedCatalog());
        assertThat(ValueValidator.validate(catalog, "no_such_field", json("\"x\""))).contains("field id not in catalog");
    }

    @Nested
    class Normalize {
        final FieldDefinition age = field(FieldType.INTEGER, NONE);

        @Test
        void integralFloatBecomesInteger() {
            assertThat(ValueValidator.normalize(age, json("54.0"))).isEqualTo(IntNode.valueOf(54));
            assertThat(ValueValidator.normalize(age, json("1e2"))).isEqualTo(IntNode.valueOf(100));
            assertThat(ValueValidator.normalize(age, json("-0.0"))).isEqualTo(IntNode.valueOf(0));
            assertThat(ValueValidator.normalize(age, json("4.0e12"))).isEqualTo(LongNode.valueOf(4_000_000_000_000L));
        }

        @Test
        void otherValuesAreUnchanged() {
            JsonNode integer = json("54");
            assertThat(ValueValidator.normalize(age, integer)).isSameAs(integer);
            JsonNode numberField = json("54.0");
            assertThat(ValueValidator.normalize(field(FieldType.NUMBER, NONE), numberField)).isSameAs(numberField);
            JsonNode text = json("\"54\"");
            assertThat(ValueValidator.normalize(field(FieldType.STRING, NONE), text)).isSameAs(text);
        }
    }

    // --- helpers ---

    static FieldDefinition field(FieldType type, FieldValidation validation, String... codes) {
        List<FieldOption> options = java.util.Arrays.stream(codes).map(c -> new FieldOption(c, c)).toList();
        return new FieldDefinition("test_field", "Test field", "main", type, options, validation, null);
    }

    static FieldValidation limits(String min, String max) {
        return new FieldValidation(null,
                min == null ? null : new FieldValidation.Limit(new java.math.BigDecimal(min), min),
                max == null ? null : new FieldValidation.Limit(new java.math.BigDecimal(max), max));
    }

    static JsonNode json(String raw) {
        try {
            return TestFiles.JSON.readTree(raw);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void assertValid(FieldDefinition field, String... raws) {
        for (String raw : raws) {
            assertThat(ValueValidator.validate(field, json(raw))).as("value %s", raw).isEmpty();
        }
    }

    private static void assertInvalid(FieldDefinition field, String reasonStart, String... raws) {
        for (String raw : raws) {
            assertThat(ValueValidator.validate(field, json(raw))).as("value %s", raw)
                    .hasValueSatisfying(reason -> assertThat(reason).startsWith(reasonStart));
        }
    }
}
