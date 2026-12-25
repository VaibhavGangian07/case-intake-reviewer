package com.caseintake.duplicates;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.catalog.FieldDefinition;
import com.caseintake.duplicates.CaseComparison.Agreement;
import com.caseintake.duplicates.DuplicateDetector.Confidence;
import com.caseintake.duplicates.DuplicateDetector.Group;
import com.caseintake.output.ExtractionOutput;
import com.caseintake.output.FieldResult;
import com.caseintake.output.OutputCase;
import com.caseintake.output.OutputJson;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.caseintake.extraction.ExtractionFixtures.CATALOG;
import static com.caseintake.extraction.ExtractionFixtures.REPO;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Duplicate detection on cases built from the committed catalog. The examples follow the shapes the documents
 * have: one patient reported by a pharmacist and by a cardiologist, and two different patients with the same drug,
 * the same reaction, the same age and sex.
 */
class DuplicateDetectorTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final DuplicateRules RULES = DuplicateRules.DEFAULT;

    /** A case: the given field values extracted, every other catalog field unknown. */
    private static OutputCase kase(int index, String label, Map<String, Object> values) {
        Map<String, FieldResult> fields = new LinkedHashMap<>();
        for (FieldDefinition f : CATALOG.fields()) {
            Object v = values.get(f.id());
            fields.put(f.id(), v == null ? FieldResult.unknown("not stated")
                    : v == CONFLICT ? FieldResult.conflict("two values", null)
                    : FieldResult.extracted(JSON.valueToTree(v), com.caseintake.output.Confidence.HIGH, List.of(), null));
        }
        return new OutputCase(index, label, fields);
    }

    private static final Object CONFLICT = new Object();

    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], pairs[i + 1]);
        return m;
    }

    private static Map<String, Object> with(Map<String, Object> base, Object... changes) {
        Map<String, Object> m = new LinkedHashMap<>(base);
        Map<String, Object> c = values(changes);
        c.forEach((k, v) -> {
            if (v == null) m.remove(k);
            else m.put(k, v);
        });
        return m;
    }

    private static ExtractionOutput doc(String id, OutputCase... cases) {
        return new ExtractionOutput(id, "1.0", "test/model", List.of(), Arrays.asList(cases));
    }

    private static ExtractionOutput doc(String id, Map<String, Object> values) {
        return doc(id, kase(0, id + " patient", values));
    }

    private static List<Group> detect(ExtractionOutput... outputs) {
        return DuplicateDetector.detect(CATALOG, RULES, List.of(outputs));
    }

    /** A pharmacist's report of an elderly woman's bradycardia on digoxin. */
    private static final Map<String, Object> PHARMACIST = values(
            "patient_initials", "E.W.", "patient_age_years", 81, "patient_sex", "female",
            "suspect_drug_name", "Digoxin", "suspect_drug_dose_value", 0.25, "suspect_drug_dose_unit", "mg",
            "suspect_drug_route", "oral", "suspect_drug_start_date", "2026-01-05",
            "event_terms", List.of("nausea", "dizziness", "bradycardia"),
            "reporter_type", "pharmacist", "report_date", "2026-02-20", "country", "Germany");

    /** The cardiologist's report of the same patient and reaction: other words, other reporter, other date. */
    private static final Map<String, Object> CARDIOLOGIST = values(
            "patient_initials", "EW", "patient_age_years", 81, "patient_sex", "female",
            "suspect_drug_name", "digoxin", "suspect_drug_dose_value", 0.250, "suspect_drug_dose_unit", "mg",
            "suspect_drug_route", "oral", "suspect_drug_start_date", "2026-01-05",
            "event_terms", List.of("Bradycardia", "Nausea", "dizziness", "atrioventricular block second degree"),
            "event_onset_date", "2026-02-13", "event_outcome", "recovered", "seriousness_criteria", List.of("hospitalization"),
            "reporter_type", "physician", "report_date", "2026-02-24", "country", "Germany");

    /** A dermatologist's patient with a rash on amoxicillin. */
    private static final Map<String, Object> LEEDS = values(
            "patient_initials", "MK", "patient_age_years", 54, "patient_sex", "female",
            "suspect_drug_name", "amoxicillin", "suspect_drug_dose_value", 500, "suspect_drug_dose_unit", "mg",
            "suspect_drug_route", "oral", "suspect_drug_start_date", "2026-03-02",
            "event_terms", List.of("maculopapular rash", "lip swelling"), "event_onset_date", "2026-03-04",
            "reporter_type", "physician", "report_date", "2026-03-10", "country", "United Kingdom");

    /** Another 54-year-old woman, elsewhere, months later, with the same drug and the same kind of rash. */
    private static final Map<String, Object> VALENCIA = values(
            "patient_initials", "AS", "patient_age_years", 54, "patient_sex", "female",
            "suspect_drug_name", "Amoxicillin", "suspect_drug_dose_value", 500, "suspect_drug_dose_unit", "mg",
            "suspect_drug_route", "oral", "suspect_drug_start_date", "2026-05-11",
            "event_terms", List.of("Rash maculo-papular", "pruritus"), "event_onset_date", "2026-05-14",
            "reporter_type", "other_health_professional", "report_date", "2026-05-21", "country", "Spain");

    // --- true duplicates ---

    @Test
    void twoReportsOfTheSamePatientDrugAndReactionAreOneGroupAtHighConfidence() {
        List<Group> groups = detect(doc("S02", CARDIOLOGIST), doc("S01", PHARMACIST), doc("D01", LEEDS));

        assertThat(groups).hasSize(1);
        Group g = groups.get(0);
        assertThat(g.documentIds()).containsExactly("S01", "S02");
        assertThat(g.confidence()).isEqualTo(Confidence.HIGH);
        assertThat(g.reason())
                .startsWith("S01 case 1 (S01 patient) and S02 case 1 (S02 patient): same patient (Patient initials E.W.; ")
                .contains("same suspect drug (Suspect drug Digoxin;")
                .contains("Drug start date 2026-01-05")
                .contains("same reaction (Reactions bradycardia, dizziness, nausea)")
                .contains("Different: Reporter, Report date.");
        assertThat(g.matches()).singleElement().satisfies(m -> {
            assertThat(m.first().documentId()).isEqualTo("S01");
            assertThat(agreement(m.fields(), "patient_initials")).isEqualTo(Agreement.SAME);
            assertThat(agreement(m.fields(), "suspect_drug_dose_value")).isEqualTo(Agreement.SAME);
            assertThat(agreement(m.fields(), "event_terms")).isEqualTo(Agreement.OVERLAP);
            assertThat(agreement(m.fields(), "event_onset_date")).isEqualTo(Agreement.ONLY_SECOND);
            assertThat(agreement(m.fields(), "reporter_type")).isEqualTo(Agreement.DIFFERENT);
            assertThat(agreement(m.fields(), "concomitant_drugs")).isEqualTo(Agreement.NEITHER);
        });
    }

    @Test
    void anEmptyListBothReportsGiveReadsAsNone() {
        List<Group> groups = detect(doc("S01", with(PHARMACIST, "concomitant_drugs", List.of())),
                doc("S02", with(CARDIOLOGIST, "concomitant_drugs", List.of())));
        assertThat(groups.get(0).reason()).contains("Concomitant drugs none)");
    }

    @Test
    void threeReportsOfOneCaseAreOneGroup() {
        List<Group> groups = detect(doc("A1", PHARMACIST), doc("B2", CARDIOLOGIST),
                doc("C3", with(PHARMACIST, "reporter_type", "consumer")), doc("D01", LEEDS));
        assertThat(groups).singleElement().satisfies(g -> {
            assertThat(g.documentIds()).containsExactly("A1", "B2", "C3");
            assertThat(g.matches()).hasSize(3);
        });
    }

    @Test
    void theMatchingCaseOfADocumentWithSeveralIsTheOneReferenced() {
        ExtractionOutput both = doc("M1", kase(0, "Mother", LEEDS), kase(1, "Child", PHARMACIST));
        List<Group> groups = detect(both, doc("M2", CARDIOLOGIST));
        assertThat(groups).singleElement().satisfies(g -> {
            assertThat(g.matches().get(0).first().caseIndex()).isEqualTo(1);
            assertThat(g.reason()).startsWith("M1 case 2 (Child) and M2 case 1");
        });
    }

    // --- not duplicates ---

    @Test
    void twoPatientsWithTheSameDrugReactionAgeAndSexAreNotDuplicates() {
        assertThat(detect(doc("D01", LEEDS), doc("S04", VALENCIA))).isEmpty();
        // Without the initials, the different start of treatment still tells them apart.
        assertThat(detect(doc("D01", LEEDS), doc("S04", with(VALENCIA, "patient_initials", null)))).isEmpty();
        // With neither initials nor dates, age and sex are not enough to say it is the same patient.
        Map<String, Object> bare = with(VALENCIA, "patient_initials", null, "suspect_drug_start_date", null,
                "event_onset_date", null);
        assertThat(detect(doc("D01", with(LEEDS, "suspect_drug_start_date", null, "event_onset_date", null)),
                doc("S04", bare))).isEmpty();
    }

    @Test
    void sharingOnlyADrugAndAReactionIsNotADuplicate() {
        Map<String, Object> noPatient = with(CARDIOLOGIST, "patient_initials", null, "patient_age_years", null,
                "patient_sex", null);
        assertThat(detect(doc("S01", PHARMACIST), doc("X1", noPatient))).isEmpty();
    }

    @Test
    void theSamePatientWithAnotherDrugOrAnotherReactionIsNotADuplicate() {
        assertThat(detect(doc("S01", PHARMACIST), doc("X1", with(CARDIOLOGIST, "suspect_drug_name", "bisoprolol"))))
                .isEmpty();
        assertThat(detect(doc("S01", PHARMACIST), doc("X1", with(CARDIOLOGIST, "suspect_drug_start_date", "2025-06-01"))))
                .as("another course of treatment").isEmpty();
        assertThat(detect(doc("S01", PHARMACIST), doc("X1", with(CARDIOLOGIST, "event_terms", List.of("hip fracture")))))
                .isEmpty();
    }

    @Test
    void twoCasesOfOneDocumentAreNeverDuplicatesOfEachOther() {
        assertThat(detect(doc("T1", kase(0, "First", PHARMACIST), kase(1, "Second", CARDIOLOGIST)))).isEmpty();
    }

    // --- uncertain matches ---

    @Test
    void lessCorroborationGivesMediumConfidence() {
        // Initials missing on one side: age and sex agree, and the start of treatment confirms it.
        List<Group> dateOnly = detect(doc("S01", PHARMACIST), doc("X1", with(CARDIOLOGIST, "patient_initials", null)));
        assertThat(dateOnly).singleElement().extracting(Group::confidence).isEqualTo(Confidence.MEDIUM);

        // Initials, age and sex agree, but no date to confirm the same episode.
        List<Group> patientOnly = detect(doc("S01", with(PHARMACIST, "suspect_drug_start_date", null)),
                doc("X1", with(CARDIOLOGIST, "suspect_drug_start_date", null, "event_onset_date", null)));
        assertThat(patientOnly).singleElement().extracting(Group::confidence).isEqualTo(Confidence.MEDIUM);
    }

    @Test
    void conflictAndUnknownValuesNeitherConfirmNorRuleOut() {
        List<Group> groups = detect(doc("S01", PHARMACIST), doc("X1", with(CARDIOLOGIST, "patient_age_years", CONFLICT)));
        assertThat(groups).singleElement().satisfies(g -> {
            assertThat(g.confidence()).isEqualTo(Confidence.MEDIUM);
            assertThat(agreement(g.matches().get(0).fields(), "patient_age_years")).isEqualTo(Agreement.ONLY_FIRST);
        });
    }

    // --- the file and the setup ---

    @Test
    void theFileFitsTheSchemaAndIsTheSameEveryTime() throws Exception {
        List<Group> groups = detect(doc("S02", CARDIOLOGIST), doc("S01", PHARMACIST));
        byte[] file = DuplicateDetector.toJson(groups);
        JsonNode tree = JSON.readTree(file);

        assertThat(DuplicateDetector.problems(tree)).isEmpty();
        assertThat(tree.get("groups").get(0).get("document_ids")).extracting(JsonNode::asText).containsExactly("S01", "S02");
        assertThat(tree.get("groups").get(0).get("confidence").asText()).isEqualTo("high");
        assertThat(tree.get("groups").get(0).fieldNames()).toIterable()
                .containsExactly("document_ids", "confidence", "reason");
        assertThat(DuplicateDetector.toJson(detect(doc("S01", PHARMACIST), doc("S02", CARDIOLOGIST)))).isEqualTo(file);
        assertThat(JSON.readTree(DuplicateDetector.toJson(List.of())).toString()).isEqualTo("{\"groups\":[]}");
    }

    @Test
    void theSchemaCheckFindsWhatTheSchemaForbids() throws Exception {
        assertThat(DuplicateDetector.problems(JSON.readTree("{\"groups\":[],\"extra\":1}")))
                .containsExactly("has a property 'extra' the schema does not allow");
        assertThat(DuplicateDetector.problems(JSON.readTree("{\"groups\":[{\"document_ids\":[\"D01\"]}]}")))
                .containsExactly("groups[0].document_ids must list at least two document ids");
        assertThat(DuplicateDetector.problems(JSON.readTree("{\"groups\":[{\"document_ids\":[\"A\",\"B\"],\"confidence\":\"sure\"}]}")))
                .containsExactly("groups[0].confidence must be high, medium or low");
        assertThat(DuplicateDetector.problems(JSON.readTree("[]"))).containsExactly("is not a JSON object");
    }

    @Test
    void sectionsTheCatalogDoesNotHaveAreReportedAndNothingIsDetected() {
        DuplicateRules wrong = new DuplicateRules("person", "drug", "reaction");
        assertThat(DuplicateDetector.missingSections(CATALOG, wrong)).containsExactly("person", "reaction");
        assertThat(DuplicateDetector.detect(CATALOG, wrong, List.of(doc("S01", PHARMACIST), doc("S02", CARDIOLOGIST))))
                .isEmpty();
        assertThat(DuplicateDetector.missingSections(CATALOG, RULES)).isEmpty();
    }

    @Test
    void noneOfTheCommittedCoreOutputsDescribeTheSameCase() throws Exception {
        List<ExtractionOutput> outputs = new ArrayList<>();
        for (String id : List.of("D01", "D02", "D03", "D04", "D05", "D06", "D07", "D08")) {
            outputs.add(OutputJson.bind(OutputJson.readTree(Files.readAllBytes(REPO.resolve("out/" + id + ".json")))).orElseThrow());
        }
        assertThat(DuplicateDetector.detect(CATALOG, RULES, outputs)).isEmpty();
    }

    // --- field comparison ---

    @Test
    void valuesAreComparedByTheirCatalogType() {
        FieldCatalog c = CATALOG;
        OutputCase a = kase(0, "a", values("patient_initials", "E.W.", "suspect_drug_dose_value", 0.25,
                "event_terms", List.of("Rash maculo-papular", "itching"), "seriousness_criteria", List.of("hospitalization"),
                "concomitant_drugs", List.of()));
        OutputCase b = kase(0, "b", values("patient_initials", "e w", "suspect_drug_dose_value", 0.250,
                "event_terms", List.of("maculopapular rash"), "seriousness_criteria", List.of("hospitalization", "death"),
                "concomitant_drugs", List.of(), "country", "Germany"));
        var fields = CaseComparison.compare(c, a, b);
        assertThat(agreement(fields, "patient_initials")).isEqualTo(Agreement.SAME);
        assertThat(agreement(fields, "suspect_drug_dose_value")).isEqualTo(Agreement.SAME);
        assertThat(agreement(fields, "event_terms")).isEqualTo(Agreement.OVERLAP);
        assertThat(fields.stream().filter(f -> f.field().id().equals("event_terms")).findFirst().orElseThrow().shared())
                .containsExactly("maculopapular rash");
        assertThat(agreement(fields, "seriousness_criteria")).isEqualTo(Agreement.OVERLAP);
        assertThat(agreement(fields, "concomitant_drugs")).isEqualTo(Agreement.SAME);
        assertThat(agreement(fields, "country")).isEqualTo(Agreement.ONLY_SECOND);
        assertThat(agreement(fields, "report_date")).isEqualTo(Agreement.NEITHER);
        assertThat(fields).hasSize(CATALOG.fields().size());
    }

    private static Agreement agreement(List<CaseComparison.FieldComparison> fields, String id) {
        return fields.stream().filter(f -> f.field().id().equals(id)).findFirst().orElseThrow().agreement();
    }
}
