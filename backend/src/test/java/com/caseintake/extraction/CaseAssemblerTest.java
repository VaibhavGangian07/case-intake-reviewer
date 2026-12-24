package com.caseintake.extraction;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.catalog.FieldDefinition;
import com.caseintake.catalog.FieldType;
import com.caseintake.extraction.CaseAssembler.Assembly;
import com.caseintake.output.Confidence;
import com.caseintake.output.ExtractionOutput;
import com.caseintake.output.FieldResult;
import com.caseintake.output.FieldStatus;
import com.caseintake.output.OutputCase;
import com.caseintake.output.OutputValidator;
import com.caseintake.output.Provenance;
import com.caseintake.provenance.DocumentText;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Predicate;

import static com.caseintake.extraction.ExtractionFixtures.CATALOG;
import static com.caseintake.extraction.ExtractionFixtures.answer;
import static com.caseintake.extraction.ExtractionFixtures.candidate;
import static com.caseintake.extraction.ExtractionFixtures.extracted;
import static org.assertj.core.api.Assertions.assertThat;

/** Java's decisions on the model's answer. Fields are chosen by catalog type, never by id. */
class CaseAssemblerTest {

    static final String MODEL = "gemini/gemini-3.5-flash-lite";

    /** Two patients, one reporter, one drug; "Mrs A.B." occurs twice. */
    static final DocumentText TWO_PATIENTS = DocumentText.of("""
            From: Dr Ana Ruiz, physician, Leeds.
            Mother: Mrs A.B., a 31-year-old woman, took lamotrigine 100 mg by mouth and developed a rash.
            Infant: baby C.B., a newborn boy, developed jaundice after exposure to lamotrigine.
            Follow-up: Mrs A.B. has recovered.
            """);

    static Assembly assemble(DocumentText doc, ObjectNode answer) {
        try {
            ModelExtraction parsed = ModelExtractionParser.parse(answer.toString());
            Assembly a = new CaseAssembler(CATALOG, doc).assemble("X1", MODEL, parsed);
            assertThat(OutputValidator.validate(a.output(), CATALOG, doc)).as("output contract").isEmpty();
            return a;
        } catch (UnusableResponseException e) {
            throw new AssertionError(e);
        }
    }

    static ObjectNode mother() {
        return candidate(CATALOG, "Mother", "Mother: Mrs A.B.", "31-year-old woman", "Dr Ana Ruiz", "lamotrigine", "developed a rash");
    }

    static ObjectNode infant() {
        return candidate(CATALOG, "Infant", "baby C.B.", "a newborn boy", "Dr Ana Ruiz", "exposure to lamotrigine", "developed jaundice");
    }

    static String idOf(Predicate<FieldDefinition> p) {
        return CATALOG.fields().stream().filter(p).findFirst().orElseThrow().id();
    }

    static String idOfType(FieldType type) {
        return idOf(f -> f.type() == type);
    }

    static ObjectNode field(ObjectNode candidate, String id) {
        return (ObjectNode) candidate.get("fields").get(id);
    }

    @Nested
    class RecordedD01 {

        private final DocumentText d01 = ExtractionFixtures.document("D01");
        private final Assembly a = assemble(d01, ExtractionFixtures.recordedD01Answer());

        @Test
        void givesOneCaseWithEveryFieldVerified() {
            ExtractionOutput out = a.output();
            assertThat(out.documentId()).isEqualTo("X1");
            assertThat(out.catalogVersion()).isEqualTo(CATALOG.version());
            assertThat(out.model()).isEqualTo(MODEL);
            assertThat(out.flags()).isEmpty();
            assertThat(out.cases()).hasSize(1);
            OutputCase c = out.cases().get(0);
            assertThat(c.fields().keySet()).containsExactlyElementsOf(CATALOG.fields().stream().map(FieldDefinition::id).toList());
            assertThat(c.fields().values()).allMatch(f -> f.status() == FieldStatus.EXTRACTED);
            for (FieldResult f : c.fields().values()) {
                for (Provenance p : f.provenance()) {
                    assertThat(d01.slice(p.start(), p.end())).isEqualTo(p.quote());
                }
            }
            assertThat(a.decisions()).singleElement().satisfies(d -> {
                assertThat(d.isCase()).isTrue();
                assertThat(d.checks()).allMatch(CandidateDecision.CriterionCheck::met);
            });
        }
    }

    @Nested
    class Eligibility {

        @Test
        void twoVerifiedPatientsAreTwoCases() {
            Assembly a = assemble(TWO_PATIENTS, answer(mother(), infant()));
            assertThat(a.output().cases()).extracting(OutputCase::caseIndex, OutputCase::label)
                    .containsExactly(org.assertj.core.groups.Tuple.tuple(0, "Mother"), org.assertj.core.groups.Tuple.tuple(1, "Infant"));
            assertThat(a.output().flags()).containsExactly(CaseAssembler.MULTIPLE_PATIENTS);
        }

        @Test
        void aCriterionTheModelCallsAbsentRejectsTheCandidate() {
            ObjectNode infant = infant();
            ((ObjectNode) infant.at("/minimum_criteria/identifiable_patient")).put("status", "unclear");
            Assembly a = assemble(TWO_PATIENTS, answer(mother(), infant));

            assertThat(a.output().cases()).extracting(OutputCase::label).containsExactly("Mother");
            assertThat(a.output().flags()).containsExactly("Infant is not a case: identifiable_patient is unclear according to the model");
            assertThat(a.decisions().get(1).caseIndex()).isEqualTo(-1);
        }

        @Test
        void aPresentCriterionWhoseQuotesAreNotInTheDocumentRejectsTheCandidate() {
            ObjectNode mother = mother();
            ((ArrayNode) mother.at("/minimum_criteria/reporter/quotes")).removeAll().add("Dr Smith, GP");
            Assembly a = assemble(TWO_PATIENTS, answer(mother));

            assertThat(a.output().cases()).isEmpty();
            assertThat(a.output().flags()).containsExactly(
                    "Mother is not a case: reporter has no supporting quote found in the document");
        }

        @Test
        void oneLocatedQuoteIsEnoughForACriterion() {
            ObjectNode mother = mother();
            ((ArrayNode) mother.at("/minimum_criteria/adverse_event/quotes")).add("hives everywhere");
            assertThat(assemble(TWO_PATIENTS, answer(mother)).output().cases()).hasSize(1);
        }

        @Test
        void withoutAVerifiedAdverseEventTheDocumentIsFlaggedNoAdverseEvent() {
            ObjectNode mother = mother();
            ((ObjectNode) mother.at("/minimum_criteria/adverse_event")).put("status", "absent");
            Assembly a = assemble(TWO_PATIENTS, answer(mother));
            assertThat(a.output().cases()).isEmpty();
            assertThat(a.output().flags()).containsExactly(CaseAssembler.NO_ADVERSE_EVENT,
                    "Mother is not a case: adverse_event is absent according to the model");
        }

        @Test
        void noCandidateMeansNoCaseAndNoAdverseEvent() {
            Assembly a = assemble(TWO_PATIENTS, answer());
            assertThat(a.output().cases()).isEmpty();
            assertThat(a.output().flags()).containsExactly(CaseAssembler.NO_ADVERSE_EVENT);
            assertThat(a.decisions()).isEmpty();
        }

        @Test
        void listsEveryFailedCriterion() {
            ObjectNode mother = mother();
            ((ObjectNode) mother.at("/minimum_criteria/reporter")).put("status", "absent");
            ((ArrayNode) mother.at("/minimum_criteria/suspect_drug/quotes")).removeAll();
            Assembly a = assemble(TWO_PATIENTS, answer(mother));
            assertThat(a.output().flags()).containsExactly("Mother is not a case: reporter is absent according to the model; "
                    + "suspect_drug has no supporting quote found in the document");
        }

        @Test
        void aBlankLabelGetsAPositionalOne() {
            ObjectNode mother = mother().put("label", " ");
            assertThat(assemble(TWO_PATIENTS, answer(mother)).output().cases().get(0).label()).isEqualTo("Candidate 1");
        }
    }

    @Nested
    class Fields {

        private final String integerId = idOfType(FieldType.INTEGER);
        private final String patternId = idOf(f -> f.type() == FieldType.STRING && f.validation().pattern() != null);
        private final String codedId = idOfType(FieldType.CODED);
        private final String listId = idOfType(FieldType.STRING_LIST);

        private FieldResult only(ObjectNode candidate, String id) {
            return assemble(TWO_PATIENTS, answer(candidate)).output().cases().get(0).fields().get(id);
        }

        @Test
        void aVerifiedValueIsExtractedWithTheDocumentsOwnSpan() {
            ObjectNode m = mother();
            extracted(field(m, integerId), 31, "high", "31-year-old");
            FieldResult r = only(m, integerId);
            assertThat(r.status()).isEqualTo(FieldStatus.EXTRACTED);
            assertThat(r.value().intValue()).isEqualTo(31);
            assertThat(r.confidence()).isEqualTo(Confidence.HIGH);
            int start = TWO_PATIENTS.text().indexOf("31-year-old");
            assertThat(r.provenance()).containsExactly(new Provenance("31-year-old", start, start + 11, null));
        }

        @Test
        void anIntegralFloatIsWrittenAsAnInteger() {
            ObjectNode m = mother();
            extracted(field(m, integerId), 31.0, "medium", "31-year-old");
            FieldResult r = only(m, integerId);
            assertThat(r.status()).isEqualTo(FieldStatus.EXTRACTED);
            assertThat(r.value().isIntegralNumber()).isTrue();
        }

        @Test
        void aValueThatFailsTheCatalogIsUnknownWithTheReason() {
            ObjectNode m = mother();
            extracted(field(m, patternId), "A.B.", "high", "Mrs A.B.");
            FieldResult r = only(m, patternId);
            assertThat(r.status()).isEqualTo(FieldStatus.UNKNOWN);
            assertThat(r.value()).isNull();
            assertThat(r.note()).startsWith("Not verified: the model's value \"A.B.\" fails the catalog: ");
        }

        @Test
        void aCodeThatIsNotAnOptionIsUnknown() {
            ObjectNode m = mother();
            extracted(field(m, codedId), "Woman", "high", "31-year-old woman");
            assertThat(only(m, codedId).status()).isEqualTo(FieldStatus.UNKNOWN);
        }

        @Test
        void aQuoteNotInTheDocumentMakesTheFieldUnknown() {
            ObjectNode m = mother();
            extracted(field(m, integerId), 31, "high", "31-year-old", "aged thirty-one");
            FieldResult r = only(m, integerId);
            assertThat(r.status()).isEqualTo(FieldStatus.UNKNOWN);
            assertThat(r.note()).isEqualTo("Unverified evidence: quote \"aged thirty-one\": the quote does not occur in the document.");
        }

        @Test
        void anExtractedValueWithoutQuotesIsUnknown() {
            ObjectNode m = mother();
            extracted(field(m, integerId), 31, "high");
            assertThat(only(m, integerId).note()).isEqualTo("No supporting quote was given.");
        }

        @Test
        void aMissingOrInvalidConfidenceIsUnknown() {
            ObjectNode m = mother();
            extracted(field(m, integerId), 31, "certain", "31-year-old");
            assertThat(only(m, integerId).note()).startsWith("Not verified: the model gave no valid confidence");
            extracted(field(m, integerId), 31, null, "31-year-old");
            assertThat(only(m, integerId).status()).isEqualTo(FieldStatus.UNKNOWN);
        }

        @Test
        void extractedWithoutAValueIsUnknown() {
            ObjectNode m = mother();
            extracted(field(m, integerId), null, "high", "31-year-old");
            assertThat(only(m, integerId).note()).isEqualTo("Not verified: the model marked it extracted but gave no value.");
        }

        @Test
        void anUnknownStatusNameIsUnknown() {
            ObjectNode m = mother();
            extracted(field(m, integerId), 31, "high", "31-year-old").put("status", "probably");
            assertThat(only(m, integerId).note()).contains("the model's status 'probably' is not one of extracted, unknown, conflict");
        }

        @Test
        void unknownKeepsTheModelsNoteAndDropsAnyValue() {
            ObjectNode m = mother();
            field(m, patternId).put("note", "Initials withheld").put("value", "AB");
            FieldResult r = only(m, patternId);
            assertThat(r).isEqualTo(FieldResult.unknown("Initials withheld"));
        }

        @Test
        void aConflictWithCandidatesKeepsItsLocatedQuotes() {
            ObjectNode m = mother();
            ObjectNode f = field(m, integerId).put("status", "conflict").put("note", "31 or 13");
            ((ArrayNode) f.get("quotes")).add("31-year-old").add("thirteen");
            FieldResult r = only(m, integerId);
            assertThat(r.status()).isEqualTo(FieldStatus.CONFLICT);
            assertThat(r.note()).isEqualTo("31 or 13");
            assertThat(r.provenance()).extracting(Provenance::quote).containsExactly("31-year-old");
        }

        @Test
        void aConflictWithoutCandidatesIsUnknown() {
            ObjectNode m = mother();
            field(m, integerId).put("status", "conflict");
            assertThat(only(m, integerId).note()).isEqualTo("Not verified: the model reported a conflict but listed no candidate values.");
        }

        @Test
        void aMalformedFieldIsUnknownWithTheProblem() {
            ObjectNode m = mother();
            ((ObjectNode) m.get("fields")).put(integerId, 31);
            assertThat(only(m, integerId).note()).isEqualTo("Not verified: the model's answer for this field is not an object.");
        }

        @Test
        void anEmptyListIsAValidExtractedValue() {
            ObjectNode m = mother();
            extracted(field(m, listId), List.of(), "medium", "developed a rash");
            FieldResult r = only(m, listId);
            assertThat(r.status()).isEqualTo(FieldStatus.EXTRACTED);
            assertThat(r.value().isEmpty()).isTrue();
        }

        @Test
        void quotesAreLocatedNearTheCandidatesIdentity() {
            ObjectNode m = mother();
            String initialsId = patternId;
            extracted(field(m, initialsId), "AB", "high", "Mrs A.B.");
            int first = TWO_PATIENTS.text().indexOf("Mrs A.B.");
            assertThat(only(m, initialsId).provenance().get(0).start()).isEqualTo(first);

            ObjectNode later = mother().put("identity_quote", "Follow-up: Mrs A.B.");
            extracted(field(later, initialsId), "AB", "high", "Mrs A.B.");
            assertThat(only(later, initialsId).provenance().get(0).start()).isEqualTo(TWO_PATIENTS.text().lastIndexOf("Mrs A.B."));
        }

        @Test
        void eachCaseUsesItsOwnAnswers() {
            ObjectNode m = mother();
            ObjectNode i = infant();
            extracted(field(m, integerId), 31, "high", "31-year-old");
            extracted(field(i, integerId), 0, "medium", "a newborn boy");
            List<OutputCase> cases = assemble(TWO_PATIENTS, answer(m, i)).output().cases();
            assertThat(cases.get(0).fields().get(integerId).value().intValue()).isEqualTo(31);
            assertThat(cases.get(1).fields().get(integerId).value().intValue()).isZero();
        }
    }

    @Nested
    class CatalogChanges {

        @Test
        void aFieldTheModelDidNotAnswerIsUnknownAndAFieldOutsideTheCatalogIsIgnored() {
            ObjectNode json = ExtractionFixtures.catalogJson();
            ((ArrayNode) json.get("fields")).addObject().put("id", "batch_number").put("label", "Batch")
                    .put("section", json.get("sections").get(1).get("id").asText()).put("type", "string");
            FieldCatalog changed = ExtractionFixtures.catalog(json);

            ObjectNode answer = ExtractionFixtures.recordedD01Answer();
            ((ObjectNode) answer.at("/candidates/0/fields")).putObject("patient_weight").put("status", "extracted");
            DocumentText d01 = ExtractionFixtures.document("D01");
            ExtractionOutput out;
            try {
                out = new CaseAssembler(changed, d01).assemble("D01", MODEL, ModelExtractionParser.parse(answer.toString())).output();
            } catch (UnusableResponseException e) {
                throw new AssertionError(e);
            }

            assertThat(OutputValidator.validate(out, changed, d01)).isEmpty();
            OutputCase c = out.cases().get(0);
            assertThat(c.fields()).containsKey("batch_number").doesNotContainKey("patient_weight");
            assertThat(c.fields().get("batch_number")).isEqualTo(FieldResult.unknown("The recorded response does not contain this field. It may have been added to the catalog after the response was recorded."));
            assertThat(c.fields().values().stream().filter(f -> f.status() == FieldStatus.EXTRACTED)).hasSize(CATALOG.fields().size());
        }
    }
}
