package com.caseintake.api;

import com.caseintake.api.ReviewViews.CasePair;
import com.caseintake.api.ReviewViews.DocumentDetail;
import com.caseintake.api.ReviewViews.DocumentSummary;
import com.caseintake.api.ReviewViews.DuplicateGroup;
import com.caseintake.api.ReviewViews.Duplicates;
import com.caseintake.api.ReviewViews.FieldPair;
import com.caseintake.api.ReviewViews.OutputStatus;
import com.caseintake.api.ReviewViews.Problem;
import com.caseintake.api.ReviewViews.RunStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.caseintake.api.CommittedData.CORE;
import static com.caseintake.api.CommittedData.LISTED;
import static com.caseintake.api.CommittedData.NO_TEXT;
import static com.caseintake.api.CommittedData.JSON;
import static com.caseintake.api.CommittedData.STRETCH;
import static com.caseintake.api.CommittedData.json;
import static com.caseintake.api.CommittedData.text;
import static com.caseintake.api.CommittedData.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the API serves for the committed data, and for each way that data can be missing or broken. */
class ReviewDataTest {

    /** The attempt each core document's committed {@code selected.json} points to (the final recorded run). */
    private static final Map<String, String> SELECTED = Map.of("D01", "attempt-0025.json", "D02", "attempt-0021.json",
            "D03", "attempt-0020.json", "D04", "attempt-0024.json", "D05", "attempt-0022.json", "D06", "attempt-0023.json",
            "D07", "attempt-0022.json", "D08", "attempt-0036.json");

    @TempDir
    Path root;

    private ReviewData data;

    @BeforeEach
    void copyCommittedData() {
        CommittedData.copyTo(root);
        data = CommittedData.reviewData(root);
    }

    // --- the committed data ---

    @Test
    void theCommittedDataServesEveryDocumentAsValidWithItsRecording() {
        List<DocumentSummary> list = data.list();

        assertThat(list).extracting(DocumentSummary::id).containsExactlyElementsOf(LISTED);
        assertThat(list).allSatisfy(d -> {
            assertThat(d.outputStatus()).isEqualTo(OutputStatus.VALID);
            assertThat(d.runStatus()).isEqualTo("ok");
            assertThat(d.recordingUsable()).isEqualTo(!d.id().equals(NO_TEXT));
            assertThat(d.textAvailable()).isEqualTo(!d.id().equals(NO_TEXT));
            assertThat(d.drift()).isFalse();
            assertThat(d.stretch()).isEqualTo(STRETCH.contains(d.id()));
            JsonNode out = json(root.resolve("out/" + d.id() + ".json"));
            assertThat(d.caseCount()).isEqualTo(out.get("cases").size());
            assertThat(d.flags()).containsExactlyElementsOf(strings(out.get("flags")));
        });
    }

    @Test
    void aDocumentWithTwoPatientsHasTwoCasesAndOneWithNoAdverseEventHasNone() {
        DocumentSummary twoPatients = summary("D04");
        assertThat(twoPatients.caseCount()).isEqualTo(2);
        assertThat(twoPatients.flags()).contains("multiple_patients");

        DocumentDetail noCase = data.document("D06");
        assertThat(noCase.outputStatus()).isEqualTo(OutputStatus.VALID);
        assertThat(noCase.output().get("cases")).isEmpty();
        assertThat(noCase.output().get("flags")).extracting(JsonNode::asText).contains("no_adverse_event");
    }

    @Test
    void theDetailServesTheTextAndTheOutputExactlyAsCommitted() {
        for (String id : CORE) {
            DocumentDetail d = data.document(id);
            assertThat(d.text()).isEqualTo(text(root.resolve("documents/" + id + ".txt")));
            assertThat(d.output()).isEqualTo(json(root.resolve("out/" + id + ".json")));
            assertThat(d.outputProblems()).isEmpty();
            assertThat(d.run().fixture()).isEqualTo(id + "/extract/" + SELECTED.get(id));
            assertThat(d.recording().fixture()).isEqualTo(id + "/extract/" + SELECTED.get(id));
        }
    }

    @Test
    void statusesConfidencesAndEvidenceArePreservedAndEveryQuoteIsTheTextAtItsOffsets() {
        Set<String> statuses = new HashSet<>();
        for (String id : CORE) {
            DocumentDetail d = data.document(id);
            for (JsonNode c : d.output().get("cases")) {
                for (JsonNode f : (Iterable<JsonNode>) c.get("fields")::elements) {
                    statuses.add(f.get("status").asText());
                    for (JsonNode p : f.path("provenance")) {
                        // All supplied documents are ASCII, so code-point offsets are string indices.
                        String atOffsets = d.text().substring(p.get("start").asInt(), p.get("end").asInt());
                        assertThat(squash(atOffsets)).isEqualTo(squash(p.get("quote").asText()));
                    }
                }
            }
        }
        assertThat(statuses).containsExactlyInAnyOrder("extracted", "unknown", "conflict");
    }

    @Test
    void titlesAreTheSubjectLineOrTheFirstLine() {
        assertThat(summary("D04").title()).startsWith("Suspected adverse drug reactions in a mother");
        assertThat(summary("D07").title()).isEqualTo("side effects from paroxetine - please read all of this");
        assertThat(summary("D01").title()).isEqualTo("St Alder Infirmary");
        assertThat(ReviewData.title("\n\n  Heading  \nbody\n")).isEqualTo("Heading");
        assertThat(ReviewData.title("Heading\n" + "line\n".repeat(12) + "Subject: in the body\n")).isEqualTo("Heading");
        assertThat(ReviewData.title("From: a\nSubject:   Hello there  \n\nbody")).isEqualTo("Hello there");
        assertThat(ReviewData.title("")).isEmpty();
    }

    // --- missing and broken outputs ---

    @Test
    void aMissingOutputIsReportedAndNothingIsInvented() throws IOException {
        Files.delete(root.resolve("out/D02.json"));

        DocumentDetail d = data.document("D02");
        assertThat(d.outputStatus()).isEqualTo(OutputStatus.MISSING);
        assertThat(d.output()).isNull();
        assertThat(d.text()).isNotEmpty();
        assertThat(summary("D02").caseCount()).isNull();
        assertThat(summary("D02").flags()).isNull();
    }

    @Test
    void anOutputThatIsNotJsonIsMalformedAndNotServed() {
        write(root.resolve("out/D01.json"), "{ not json");

        DocumentDetail d = data.document("D01");
        assertThat(d.outputStatus()).isEqualTo(OutputStatus.MALFORMED);
        assertThat(d.output()).isNull();
        assertThat(d.outputProblems()).extracting(Problem::message).containsExactly("not valid JSON");
    }

    @Test
    void anOutputWithTheWrongShapeIsMalformedWithTheSchemaProblems() throws IOException {
        ObjectNode out = (ObjectNode) json(root.resolve("out/D01.json"));
        out.remove("cases");
        write(root.resolve("out/D01.json"), JSON.writeValueAsString(out));

        DocumentDetail d = data.document("D01");
        assertThat(d.outputStatus()).isEqualTo(OutputStatus.MALFORMED);
        assertThat(d.output()).isNull();
        assertThat(d.outputProblems()).isNotEmpty();
    }

    @Test
    void anOutputThatBreaksTheContractIsServedAsInvalidWithTheProblemAtTheField() throws IOException {
        ObjectNode out = (ObjectNode) json(root.resolve("out/D01.json"));
        String field = firstExtractedField(out.get("cases").get(0));
        ObjectNode provenance = (ObjectNode) out.get("cases").get(0).get("fields").get(field).get("provenance").get(0);
        provenance.put("quote", "words that are not in the document at all");
        write(root.resolve("out/D01.json"), JSON.writeValueAsString(out));

        DocumentDetail d = data.document("D01");
        assertThat(d.outputStatus()).isEqualTo(OutputStatus.INVALID);
        assertThat(d.output()).isEqualTo(out);
        assertThat(d.outputProblems()).extracting(Problem::path)
                .anyMatch(p -> p.startsWith("/cases/0/fields/" + field + "/provenance/0"));
        assertThat(summary("D01").outputStatus()).isEqualTo(OutputStatus.INVALID);
    }

    @Test
    void anOutputForAnotherDocumentIsInvalid() throws IOException {
        ObjectNode out = (ObjectNode) json(root.resolve("out/D06.json"));
        out.put("document_id", "D07");
        write(root.resolve("out/D06.json"), JSON.writeValueAsString(out));

        assertThat(data.document("D06").outputProblems()).extracting(Problem::path).contains("/document_id");
    }

    // --- the catalog ---

    @Test
    void theCatalogIsServedAsTheFileHasIt() {
        assertThat(data.catalogJson()).isEqualTo(json(root.resolve("catalog/field_catalog.json")));
        assertThat(data.health().catalogVersion()).isEqualTo(data.catalogJson().get("catalog_version").asText());
        assertThat(data.health().documents()).isEqualTo(LISTED.size());
    }

    @Test
    void aFieldAddedToTheCatalogShowsAsMissingFromEveryCaseAndAsDriftOfTheRecordings() throws IOException {
        ObjectNode catalog = (ObjectNode) json(root.resolve("catalog/field_catalog.json"));
        ArrayNode fields = (ArrayNode) catalog.get("fields");
        ObjectNode added = fields.get(0).deepCopy();
        added.put("id", "added_for_test");
        added.put("label", "Added for test");
        fields.add(added);
        write(root.resolve("catalog/changed.json"), JSON.writeValueAsString(catalog));
        ReviewData changed = new ReviewData(root, Path.of("catalog/changed.json"));

        assertThat(changed.catalogJson().get("fields")).hasSize(fields.size());
        DocumentDetail d = changed.document("D01");
        assertThat(d.outputStatus()).isEqualTo(OutputStatus.INVALID);
        assertThat(d.output()).isEqualTo(json(root.resolve("out/D01.json")));
        assertThat(d.outputProblems()).anyMatch(p -> p.path().equals("/cases/0/fields")
                && p.message().contains("added_for_test"));
        assertThat(d.recording().usable()).isTrue();
        assertThat(d.recording().drift())
                .anyMatch(n -> n.startsWith("the catalog changed since recording"))
                .contains("the prompt changed since recording");
        assertThat(changed.list()).filteredOn(DocumentSummary::textAvailable)
                .allSatisfy(s -> assertThat(s.drift()).isTrue());
        assertThat(changed.list()).filteredOn(s -> s.caseCount() > 0)
                .allSatisfy(s -> assertThat(s.outputStatus()).isEqualTo(OutputStatus.INVALID));
    }

    @Test
    void aMissingOrBrokenCatalogMakesTheDataUnavailable() throws IOException {
        write(root.resolve("catalog/field_catalog.json"), "{\"version\": \"1.0\"}");
        assertThatThrownBy(() -> data.list()).isInstanceOf(ReviewData.UnavailableException.class)
                .hasMessageStartingWith("the catalog is not valid");

        Files.delete(root.resolve("catalog/field_catalog.json"));
        assertThatThrownBy(() -> data.health()).isInstanceOf(ReviewData.UnavailableException.class)
                .hasMessage("the catalog cannot be read");
    }

    @Test
    void aMissingDocumentsFolderMakesTheDataUnavailableWithoutNamingAPath() {
        ReviewData empty = new ReviewData(root.resolve("nowhere"), root.resolve("catalog/field_catalog.json"));
        assertThatThrownBy(empty::list).isInstanceOf(ReviewData.UnavailableException.class)
                .hasMessage("the documents folder is missing or cannot be listed");
    }

    // --- status files and recordings ---

    @Test
    void aMissingStatusFileIsReportedWhileTheOutputIsStillServed() throws IOException {
        Files.delete(root.resolve("out-meta/D03.json"));

        DocumentDetail d = data.document("D03");
        assertThat(d.run().status()).isEqualTo(RunStatus.MISSING);
        assertThat(d.run().fixture()).isNull();
        assertThat(d.outputStatus()).isEqualTo(OutputStatus.VALID);
    }

    @Test
    void aStatusFileThatIsNotOneIsUnreadable() {
        write(root.resolve("out-meta/D03.json"), "[]");
        assertThat(data.document("D03").run().status()).isEqualTo(RunStatus.UNREADABLE);

        write(root.resolve("out-meta/D03.json"), "not json");
        assertThat(data.document("D03").run().status()).isEqualTo(RunStatus.UNREADABLE);

        write(root.resolve("out-meta/D03.json"), text(root.resolve("out-meta/D04.json")));
        assertThat(data.document("D03").run().problems()).containsExactly(
                "not a case-intake-document-status/1 status file for D03");
    }

    @Test
    void aFailedRunWithItsPreviousOutputKeptShowsBoth() throws IOException {
        ObjectNode meta = (ObjectNode) json(root.resolve("out-meta/D05.json"));
        meta.put("status", "failed").put("output_written", false).put("source", (String) null)
                .put("fixture", (String) null);
        meta.putArray("problems").add("the provider returned HTTP 503");
        meta.putArray("notes").add("the prompt changed since recording");
        write(root.resolve("out-meta/D05.json"), JSON.writeValueAsString(meta));

        DocumentDetail d = data.document("D05");
        assertThat(d.run().status()).isEqualTo("failed");
        assertThat(d.run().outputWritten()).isFalse();
        assertThat(d.run().problems()).containsExactly("the provider returned HTTP 503");
        assertThat(d.run().notes()).containsExactly("the prompt changed since recording");
        assertThat(d.outputStatus()).isEqualTo(OutputStatus.VALID);
        assertThat(d.output()).isEqualTo(json(root.resolve("out/D05.json")));
    }

    @Test
    void aSelectedRecordingThatChangedIsNotUsable() throws IOException {
        Path attempt = root.resolve("fixtures/D08/extract/" + SELECTED.get("D08"));
        Files.writeString(attempt, text(attempt) + " ");

        DocumentDetail d = data.document("D08");
        assertThat(d.recording().usable()).isFalse();
        assertThat(d.recording().problems()).anyMatch(p -> p.contains("changed after it was selected"));
        assertThat(summary("D08").recordingUsable()).isFalse();
        assertThat(d.outputStatus()).isEqualTo(OutputStatus.VALID);
    }

    @Test
    void aDocumentWithoutRecordingsSaysSo() throws IOException {
        Files.delete(root.resolve("fixtures/D07/extract/selected.json"));

        DocumentDetail d = data.document("D07");
        assertThat(d.recording().usable()).isFalse();
        assertThat(d.recording().fixture()).isNull();
        assertThat(d.recording().problems()).containsExactly("no recording is selected for D07/extract");
    }

    @Test
    void recordingProblemsNameNeitherALocalPathNorFixtureContents() throws IOException {
        Files.delete(root.resolve("fixtures/D01/extract/" + SELECTED.get("D01")));
        write(root.resolve("fixtures/D02/extract/selected.json"), "{ \"secret-looking-content-xyz\": ");
        write(root.resolve("fixtures/D03/extract/" + SELECTED.get("D03")), "not json secret-looking-content-xyz");

        for (String id : List.of("D01", "D02", "D03")) {
            DocumentDetail d = data.document(id);
            assertThat(d.recording().usable()).as(id).isFalse();
            assertThat(d.recording().problems()).as(id).isNotEmpty().allSatisfy(p -> assertThat(p)
                    .doesNotContain(root.toString(), root.toString().replace('\\', '/'), "secret-looking-content-xyz",
                            "Source:", "line:"));
        }
        assertThat(data.document("D01").recording().problems()).containsExactly(SELECTED.get("D01") + " cannot be read");
    }

    @Test
    void statusFileMessagesAreServedWithoutTheLocalRoot() throws IOException {
        ObjectNode meta = (ObjectNode) json(root.resolve("out-meta/D04.json"));
        meta.put("status", "failed");
        meta.putArray("problems").add("cannot read " + root.toAbsolutePath().resolve("fixtures/D04/extract/x.json"));
        write(root.resolve("out-meta/D04.json"), JSON.writeValueAsString(meta));

        assertThat(data.document("D04").run().problems()).singleElement().satisfies(p -> {
            assertThat(p).doesNotContain(root.toAbsolutePath().toString());
            assertThat(p).endsWith("x.json");
        });
    }

    // --- which documents, and read-only ---

    @Test
    void aStretchDocumentIsListedOnceThePipelineHasWrittenForIt() throws IOException {
        Files.delete(root.resolve("out/S01.json"));
        Files.delete(root.resolve("out-meta/S01.json"));
        Files.delete(root.resolve("fixtures/S01/extract/selected.json"));
        assertThat(data.list()).extracting(DocumentSummary::id).doesNotContain("S01");

        write(root.resolve("out-meta/S01.json"), text(root.resolve("out-meta/D01.json")).replace("D01", "S01"));

        DocumentSummary s01 = summary("S01");
        assertThat(s01.stretch()).isTrue();
        assertThat(s01.outputStatus()).isEqualTo(OutputStatus.MISSING);
        assertThat(s01.recordingUsable()).isFalse();
    }

    @Test
    void aDocumentWithoutTextIsServedWithItsFileNameItsOutputAndNoText() {
        DocumentSummary s03 = summary(NO_TEXT);
        assertThat(s03.textAvailable()).isFalse();
        assertThat(s03.sourceFile()).isEqualTo("S03.pdf");
        assertThat(s03.title()).isEqualTo("S03.pdf");
        assertThat(s03.stretch()).isTrue();
        assertThat(s03.caseCount()).isZero();
        assertThat(s03.flags()).containsExactly("unsupported_format");
        assertThat(s03.outputStatus()).isEqualTo(OutputStatus.VALID);
        assertThat(s03.recordingUsable()).isFalse();

        DocumentDetail d = data.document(NO_TEXT);
        assertThat(d.text()).isNull();
        assertThat(d.recording()).isNull();
        assertThat(d.output()).isEqualTo(json(root.resolve("out/S03.json")));
        assertThat(d.run().status()).isEqualTo("ok");
        // A document with text says so, and names no other file.
        assertThat(data.document("D01").textAvailable()).isTrue();
        assertThat(data.document("D01").sourceFile()).isNull();
    }

    @Test
    void theOutputOfADocumentWithoutTextMustBeFlaggedUnsupportedWithNoCases() {
        write(root.resolve("out/S03.json"), text(root.resolve("out/D01.json")).replace("\"D01\"", "\"S03\""));

        DocumentDetail d = data.document(NO_TEXT);
        assertThat(d.outputStatus()).isEqualTo(OutputStatus.INVALID);
        assertThat(d.outputProblems()).extracting(Problem::path).contains("/flags", "/cases");
        assertThat(d.text()).isNull();
    }

    @Test
    void aStretchDocumentWithoutTextIsListedOnlyOnceThePipelineHasWrittenForIt() throws IOException {
        Files.delete(root.resolve("out/S03.json"));
        Files.delete(root.resolve("out-meta/S03.json"));
        assertThat(data.list()).extracting(DocumentSummary::id).doesNotContain(NO_TEXT);
    }

    @Test
    void anUnknownIdIsNotFoundAndCannotReachOtherFiles() {
        for (String id : List.of("D99", "../catalog/field_catalog", "d01", "", "S03.pdf", "s03")) {
            assertThatThrownBy(() -> data.document(id)).isInstanceOf(ReviewData.NotFoundException.class);
        }
    }

    @Test
    void servingWritesNothing() {
        Map<String, String> before = CommittedData.snapshot(root);
        data.health();
        data.catalogJson();
        data.list();
        CORE.forEach(data::document);
        assertThat(CommittedData.snapshot(root)).isEqualTo(before);
    }

    // --- duplicates ---

    /** D09: a second report of D01's case, word for word, so the two describe the same patient, drug and reaction. */
    private void addSecondReportOfD01() throws IOException {
        Files.copy(root.resolve("documents/D01.txt"), root.resolve("documents/D09.txt"));
        String output = CommittedData.text(root.resolve("out/D01.json")).replace("\"D01\"", "\"D09\"");
        CommittedData.write(root.resolve("out/D09.json"), output);
    }

    private void writeDuplicates(String json) {
        CommittedData.write(root.resolve("out/duplicates.json"), json);
    }

    @Test
    void withoutADuplicatesFileTheDuplicatesAreMissing() throws IOException {
        Files.deleteIfExists(root.resolve("out/duplicates.json"));
        Duplicates d = data.duplicates();
        assertThat(d.status()).isEqualTo("missing");
        assertThat(d.groups()).isEmpty();
    }

    @Test
    void aGroupComesWithTheMatchingCasesAndHowEveryFieldCompares() throws IOException {
        addSecondReportOfD01();
        writeDuplicates("{\"groups\":[{\"document_ids\":[\"D01\",\"D09\"],\"confidence\":\"high\",\"reason\":\"same\"}]}");

        Duplicates d = data.duplicates();

        assertThat(d.status()).isEqualTo("valid");
        assertThat(d.problems()).isEmpty();
        DuplicateGroup g = d.groups().get(0);
        assertThat(g.documentIds()).containsExactly("D01", "D09");
        assertThat(g.confidence()).isEqualTo("high");
        assertThat(g.reason()).isEqualTo("same");
        CasePair pair = g.pairs().get(0);
        assertThat(pair.first().documentId()).isEqualTo("D01");
        assertThat(pair.second().documentId()).isEqualTo("D09");
        assertThat(pair.first().title()).isEqualTo("St Alder Infirmary");
        assertThat(pair.supported()).isTrue();
        assertThat(pair.confidence()).isEqualTo("high");
        assertThat(pair.fields()).extracting(FieldPair::fieldId)
                .containsExactlyElementsOf(com.caseintake.extraction.ExtractionFixtures.CATALOG.fields().stream()
                        .map(com.caseintake.catalog.FieldDefinition::id).toList());
        assertThat(pair.fields()).extracting(FieldPair::agreement).doesNotContain("different");
    }

    @Test
    void aGroupTheOutputsDoNotSupportIsShownAsUnsupported() {
        writeDuplicates("{\"groups\":[{\"document_ids\":[\"D01\",\"D02\"]}]}");
        CasePair pair = data.duplicates().groups().get(0).pairs().get(0);
        assertThat(pair.supported()).isFalse();
        assertThat(pair.confidence()).isNull();
        assertThat(pair.fields()).extracting(FieldPair::agreement).contains("different");
    }

    @Test
    void aDuplicatesFileThatBreaksTheSchemaOrNamesUnknownDocumentsIsReported() {
        writeDuplicates("{\"groups\":[{\"document_ids\":[\"D01\"]}]}");
        assertThat(data.duplicates().status()).isEqualTo("malformed");
        assertThat(data.duplicates().problems()).containsExactly("groups[0].document_ids must list at least two document ids");

        writeDuplicates("not json");
        assertThat(data.duplicates().status()).isEqualTo("malformed");

        writeDuplicates("{\"groups\":[{\"document_ids\":[\"D01\",\"D99\"]}]}");
        Duplicates d = data.duplicates();
        assertThat(d.status()).isEqualTo("valid");
        assertThat(d.problems()).containsExactly("no document 'D99'");
        assertThat(d.groups().get(0).pairs()).isEmpty();
    }

    @Test
    void readingDuplicatesWritesNothing() throws IOException {
        addSecondReportOfD01();
        writeDuplicates("{\"groups\":[{\"document_ids\":[\"D01\",\"D09\"]}]}");
        Map<String, String> before = CommittedData.snapshot(root);
        data.duplicates();
        assertThat(CommittedData.snapshot(root)).isEqualTo(before);
    }

    private DocumentSummary summary(String id) {
        return data.list().stream().filter(d -> d.id().equals(id)).findFirst().orElseThrow();
    }

    private static String firstExtractedField(JsonNode c) {
        for (Map.Entry<String, JsonNode> f : (Iterable<Map.Entry<String, JsonNode>>) c.get("fields")::fields) {
            if (f.getValue().get("status").asText().equals("extracted")) {
                return f.getKey();
            }
        }
        throw new AssertionError("no extracted field");
    }

    private static List<String> strings(JsonNode array) {
        return JSON.convertValue(array, JSON.getTypeFactory().constructCollectionType(List.class, String.class));
    }

    private static String squash(String s) {
        return s.replaceAll("\\s+", " ").strip().toLowerCase();
    }
}
