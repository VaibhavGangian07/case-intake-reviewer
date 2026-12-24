package com.caseintake.output;

import com.caseintake.catalog.FieldDefinition;
import com.caseintake.catalog.FieldType;
import com.caseintake.output.OutputFixtures.Ctx;
import com.caseintake.output.OutputFixtures.Invalid;
import com.caseintake.provenance.DocumentText;
import com.caseintake.provenance.Evidence;
import com.caseintake.provenance.QuoteLocator;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.caseintake.output.OutputFixtures.CATALOG;
import static com.caseintake.output.OutputFixtures.DOCUMENT;
import static org.assertj.core.api.Assertions.assertThat;

class OutputValidatorTest {

    @Test
    void theSuppliedExampleIsValid() {
        assertThat(OutputValidator.validate(OutputFixtures.example(), CATALOG, DOCUMENT)).isEmpty();
    }

    @Test
    void theBoundExampleIsValidToo() {
        ExtractionOutput output = OutputJson.bind(OutputFixtures.example()).orElseThrow();
        assertThat(OutputValidator.validate(output, CATALOG, DOCUMENT)).isEmpty();
    }

    static List<Invalid> invalidOutputs() {
        return OutputFixtures.invalidOutputs();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidOutputs")
    void rejectsEachInvalidOutputWithAPreciseViolation(Invalid invalid) {
        ObjectNode json = invalid.apply();
        List<OutputViolation> violations = OutputValidator.validate(json, CATALOG, DOCUMENT);
        String expectedPath = OutputFixtures.resolvePath(invalid.path(), new Ctx(OutputFixtures.example()));

        assertThat(violations).as(invalid.name()).isNotEmpty();
        assertThat(violations).as(invalid.name() + ": " + violations)
                .anySatisfy(v -> {
                    assertThat(v.path()).isEqualTo(expectedPath);
                    assertThat(v.message()).contains(invalid.message());
                });
    }

    @Test
    void unknownAndConflictWithoutValueAreValid() {
        ObjectNode json = OutputFixtures.example();
        Ctx c = new Ctx(json);
        c.makeUnknown(c.firstId()).put("note", "Initials withheld by the reporter");
        String integer = c.idOfType(FieldType.INTEGER);
        c.makeUnknown(integer).put("status", "conflict").put("note", "Two ages stated: 54 and 45");
        assertThat(OutputValidator.validate(json, CATALOG, DOCUMENT)).isEmpty();
    }

    @Test
    void conflictMayCarryProvenanceOfTheConflictingStatements() {
        ObjectNode json = OutputFixtures.example();
        Ctx c = new Ctx(json);
        ObjectNode age = c.field(c.idOfType(FieldType.INTEGER));
        age.remove("value");
        age.remove("confidence");
        age.put("status", "conflict").put("note", "54 here, another age elsewhere");
        assertThat(OutputValidator.validate(json, CATALOG, DOCUMENT)).isEmpty();
    }

    @Test
    void aDocumentWithNoCaseIsValid() {
        ObjectNode json = OutputFixtures.example();
        json.putArray("cases");
        json.putArray("flags").add("no_adverse_event");
        assertThat(OutputValidator.validate(json, CATALOG, DOCUMENT)).isEmpty();
    }

    @Test
    void anOutputWithoutModelIsValid() {
        ObjectNode json = OutputFixtures.example();
        json.remove("model");
        json.putArray("cases");
        json.putArray("flags").add("unsupported_format");
        assertThat(OutputValidator.validate(json, CATALOG, DOCUMENT)).isEmpty();
    }

    @Test
    void anOutputBuiltFromLocatedEvidenceIsValid() {
        // Builds a case the way the pipeline will: every catalog field, evidence from the quote locator.
        QuoteLocator locator = new QuoteLocator(DOCUMENT);
        ObjectNode example = OutputFixtures.example();
        Map<String, FieldResult> fields = new LinkedHashMap<>();
        for (FieldDefinition f : CATALOG.fields()) {
            var json = example.get("cases").get(0).get("fields").get(f.id());
            List<String> quotes = json.get("provenance").findValuesAsText("quote");
            Evidence evidence = locator.locateAll(quotes, Optional.empty());
            fields.put(f.id(), evidence.isFullyGrounded()
                    ? FieldResult.extractedFromSpans(json.get("value"), Confidence.MEDIUM, evidence.spans(), null)
                    : FieldResult.unknown(evidence.problem().orElseThrow()));
        }
        ExtractionOutput output = new ExtractionOutput("D01", CATALOG.version(), "gemini/gemini-3.5-flash-lite",
                List.of(), List.of(new OutputCase(0, "Mrs M.K.", fields)));

        assertThat(OutputValidator.validate(output, CATALOG, DOCUMENT)).isEmpty();
        assertThat(fields.values()).allMatch(r -> r.status() == FieldStatus.EXTRACTED);
    }

    @Test
    void provenanceIsCheckedInCodePointsAgainstTheDocument() {
        DocumentText doc = DocumentText.of("😀 Mrs Q.R. reported a rash.");
        Map<String, FieldResult> fields = new LinkedHashMap<>();
        for (FieldDefinition f : CATALOG.fields()) fields.put(f.id(), FieldResult.unknown(null));
        String stringField = CATALOG.fields().stream().filter(f -> f.type() == FieldType.STRING_LIST)
                .findFirst().orElseThrow().id();
        var rash = new com.fasterxml.jackson.databind.node.ArrayNode(com.fasterxml.jackson.databind.node.JsonNodeFactory.instance).add("rash");

        fields.put(stringField, FieldResult.extracted(rash, Confidence.HIGH, List.of(new Provenance("a rash", 20, 26, null)), null));
        ExtractionOutput codePoints = new ExtractionOutput("X1", CATALOG.version(), null, List.of(), List.of(new OutputCase(0, null, fields)));
        assertThat(OutputValidator.validate(codePoints, CATALOG, doc)).isEmpty();

        fields.put(stringField, FieldResult.extracted(rash, Confidence.HIGH, List.of(new Provenance("a rash", 21, 27, null)), null));
        ExtractionOutput utf16 = new ExtractionOutput("X1", CATALOG.version(), null, List.of(), List.of(new OutputCase(0, null, fields)));
        assertThat(OutputValidator.validate(utf16, CATALOG, doc)).singleElement()
                .satisfies(v -> assertThat(v.message()).contains("but the document's text"));
    }
}
