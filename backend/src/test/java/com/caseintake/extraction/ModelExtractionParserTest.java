package com.caseintake.extraction;

import com.caseintake.extraction.ModelExtraction.Candidate;
import com.caseintake.extraction.ModelExtraction.FieldClaim;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.caseintake.extraction.ExtractionFixtures.CATALOG;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelExtractionParserTest {

    @Test
    void parsesTheRecordedD01Answer() throws Exception {
        ModelExtraction m = ModelExtractionParser.parse(ExtractionFixtures.recordedD01Response().text());

        assertThat(m.assessment().readable()).isTrue();
        assertThat(m.candidates()).hasSize(1);
        Candidate c = m.candidates().get(0);
        assertThat(c.identityQuote()).isNotBlank();
        assertThat(c.criteria()).containsOnlyKeys(Criterion.values());
        assertThat(c.criteria().values()).allMatch(cl -> cl.status() == CriterionStatus.PRESENT && !cl.quotes().isEmpty());
        assertThat(c.fields().keySet()).containsExactlyElementsOf(CATALOG.fields().stream().map(f -> f.id()).toList());
        assertThat(c.fields().values()).allMatch(f -> f.problem().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not json",
            "```json\n{\"document_assessment\": {\"readable\": true, \"note\": \"\"}, \"candidates\": []}\n```",
            "{\"document_assessment\": {\"readable\": true, \"note\": \"\"}, \"candidates\": []} trailing",
            "{\"document_assessment\": {\"readable\": true, \"note\": \"\"}, \"candidates\": [], \"candidates\": []}",
            "{\"document_assessment\": {\"readable\": true, \"note\": \"\"}, \"candidates\": [{\"x\": NaN}]}",
            "{\"document_assessment\": {\"readable\": true, \"note\": \"\"}, \"candidates\": [",
            ""})
    void rejectsAnythingButPlainJson(String text) {
        assertThatThrownBy(() -> ModelExtractionParser.parse(text)).isInstanceOf(UnusableResponseException.class);
    }

    @Test
    void anEmptyCandidateListIsAValidAnswer() throws Exception {
        ModelExtraction m = ModelExtractionParser.parse("{\"document_assessment\": {\"readable\": true, \"note\": \"complaint\"}, \"candidates\": []}");
        assertThat(m.candidates()).isEmpty();
    }

    @Test
    void documentLevelShapeProblemsMakeTheAnswerUnusable() {
        assertProblem("[]", "not a JSON object");
        assertProblem("{\"candidates\": []}", "document_assessment");
        assertProblem("{\"document_assessment\": {\"readable\": \"yes\", \"note\": \"\"}, \"candidates\": []}", "document_assessment");
        assertProblem("{\"document_assessment\": {\"readable\": true, \"note\": \"\"}}", "candidates is missing");
        assertProblem("{\"document_assessment\": {\"readable\": true, \"note\": \"\"}, \"candidates\": {}}", "candidates is missing");
    }

    @Test
    void candidateAndCriterionShapeProblemsMakeTheAnswerUnusable() {
        assertCandidateProblem(c -> c.remove("identity_quote"), "candidates[0].identity_quote is missing");
        assertCandidateProblem(c -> c.put("label", 3), "candidates[0].label");
        assertCandidateProblem(c -> c.remove("minimum_criteria"), "minimum_criteria is missing");
        assertCandidateProblem(c -> ((ObjectNode) c.get("minimum_criteria")).remove("reporter"), "minimum_criteria.reporter is missing");
        assertCandidateProblem(c -> ((ObjectNode) c.at("/minimum_criteria/suspect_drug")).put("status", "yes"), "suspect_drug.status");
        assertCandidateProblem(c -> ((ObjectNode) c.at("/minimum_criteria/adverse_event")).put("quotes", "rash"), "adverse_event.quotes");
        assertCandidateProblem(c -> ((ObjectNode) c.at("/minimum_criteria/adverse_event")).remove("reason"), "adverse_event.reason");
        assertCandidateProblem(c -> c.putArray("fields"), "fields is missing or not an object");
    }

    @Test
    void reportsEveryProblemAtOnce() {
        ObjectNode a = ExtractionFixtures.recordedD01Answer();
        ObjectNode c = (ObjectNode) a.get("candidates").get(0);
        c.remove("identity_quote");
        ((ObjectNode) c.get("minimum_criteria")).remove("reporter");
        assertThatThrownBy(() -> ModelExtractionParser.parse(a.toString()))
                .isInstanceOfSatisfying(UnusableResponseException.class, e -> assertThat(e.problems()).hasSize(2));
    }

    @Test
    void aMalformedFieldIsKeptAsAProblemWithoutSpoilingTheOthers() throws Exception {
        ObjectNode a = ExtractionFixtures.recordedD01Answer();
        ObjectNode fields = (ObjectNode) a.at("/candidates/0/fields");
        String first = fields.fieldNames().next();
        fields.put(first, "54");
        String second = CATALOG.fields().get(1).id();
        ((ObjectNode) fields.get(second)).remove("quotes");
        String third = CATALOG.fields().get(2).id();
        ((ObjectNode) fields.get(third)).put("confidence", 1);

        Candidate c = ModelExtractionParser.parse(a.toString()).candidates().get(0);
        assertThat(c.fields().get(first).problem()).contains("the model's answer for this field is not an object");
        assertThat(c.fields().get(second).problem()).contains("the model's answer for this field has no quotes");
        assertThat(c.fields().get(third).problem()).get().asString().contains("confidence");
        assertThat(c.fields().values().stream().filter(f -> f.problem().isEmpty())).hasSize(CATALOG.fields().size() - 3);
    }

    @Test
    void keepsStatusAndValueAsGivenForJavaToJudge() throws Exception {
        ObjectNode a = ExtractionFixtures.recordedD01Answer();
        ObjectNode field = (ObjectNode) a.at("/candidates/0/fields").elements().next();
        field.put("status", "probably").put("value", 54.0);
        FieldClaim claim = ModelExtractionParser.parse(a.toString()).candidates().get(0).fields().values().iterator().next();
        assertThat(claim.status()).isEqualTo("probably");
        assertThat(claim.value().doubleValue()).isEqualTo(54.0);
    }

    private static void assertProblem(String text, String expected) {
        assertThatThrownBy(() -> ModelExtractionParser.parse(text)).isInstanceOfSatisfying(UnusableResponseException.class,
                e -> assertThat(e.problems()).anySatisfy(p -> assertThat(p).contains(expected)));
    }

    private static void assertCandidateProblem(java.util.function.Consumer<ObjectNode> change, String expected) {
        ObjectNode a = ExtractionFixtures.recordedD01Answer();
        change.accept((ObjectNode) a.get("candidates").get(0));
        assertProblem(a.toString(), expected);
    }
}
