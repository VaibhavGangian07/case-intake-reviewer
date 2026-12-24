package com.caseintake.fixture;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.extraction.ExtractionException;
import com.caseintake.extraction.ExtractionFixtures;
import com.caseintake.fixture.FakeGemini.Reply;
import com.caseintake.fixture.RecordedExtractor.Mode;
import com.caseintake.fixture.RecordedExtractor.Outcome;
import com.caseintake.fixture.RecordedExtractor.Source;
import com.caseintake.llm.AttemptListener;
import com.caseintake.llm.CallPolicy;
import com.caseintake.llm.FakeTime;
import com.caseintake.llm.LlmProvider;
import com.caseintake.llm.ModelCallExecutor;
import com.caseintake.llm.RawExchange;
import com.caseintake.output.FieldResult;
import com.caseintake.output.FieldStatus;
import com.caseintake.output.OutputJson;
import com.caseintake.provenance.DocumentText;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.caseintake.extraction.ExtractionFixtures.CATALOG;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Recording and replay end to end: the real Gemini provider over loopback HTTP against {@link FakeGemini}, the real
 * extraction pipeline, and a fixture directory per test. No network beyond loopback, no real key, no real waits.
 */
class RecordedExtractorTest {

    private static final CallPolicy POLICY = new CallPolicy(3, Duration.ofSeconds(2), 4, Duration.ofSeconds(60),
            Duration.ofSeconds(120));
    private static final String D01_CALL = "D01/extract";

    @TempDir
    Path tmp;

    private Path fixtures;
    private Path out;
    private FixtureStore store;
    private FakeGemini gemini;
    private final FakeTime time = new FakeTime();
    private final DocumentText d01 = ExtractionFixtures.document("D01");
    private String catalogSha;

    @BeforeEach
    void setUp() throws IOException {
        fixtures = tmp.resolve("fixtures");
        out = tmp.resolve("out/D01.json");
        store = new FixtureStore(fixtures);
        gemini = new FakeGemini();
        catalogSha = Sha256.ofFile(ExtractionFixtures.REPO.resolve("catalog/field_catalog.json"));
    }

    @AfterEach
    void tearDown() {
        gemini.close();
    }

    private static Reply goodD01() {
        return Reply.of(200, ExtractionFixtures.recordedD01ResponseBody());
    }

    private Function<AttemptListener, ModelCallExecutor> liveAgainst(LlmProvider provider) {
        return listener -> new ModelCallExecutor(provider, POLICY, null, null, time, time, listener);
    }

    private RecordedExtractor live(Mode mode) {
        return RecordedExtractor.live(CATALOG, catalogSha, store, mode, liveAgainst(gemini.provider()));
    }

    private RecordedExtractor replay() {
        return RecordedExtractor.replay(CATALOG, catalogSha, store);
    }

    private Path callDir() {
        return fixtures.resolve(D01_CALL);
    }

    // --- recording ---

    @Test
    void recordMissingRecordsD01OnceThenReplaysItWithoutTheNetwork() throws Exception {
        gemini.then(goodD01());

        Outcome recorded = live(Mode.RECORD_MISSING).extractTo(out, "D01", d01);

        assertThat(recorded.source()).isEqualTo(Source.LIVE);
        assertThat(recorded.attempt()).isEqualTo(1);
        assertThat(gemini.requests()).isEqualTo(1);
        assertThat(files(callDir())).containsExactly("attempt-0001.json", "selected.json");
        byte[] liveOutput = Files.readAllBytes(out);

        gemini.close(); // nothing is listening any more
        Files.delete(out);
        Outcome replayed = replay().extractTo(out, "D01", d01);

        assertThat(replayed.source()).isEqualTo(Source.REPLAYED);
        assertThat(replayed.attempt()).isEqualTo(1);
        assertThat(replayed.notes()).isEmpty();
        assertThat(Files.readAllBytes(out)).isEqualTo(liveOutput);
        assertThat(replayed.result().assembly().output().model()).isEqualTo(recorded.result().assembly().output().model());
    }

    @Test
    void recordMissingReusesACompatibleRecordingAndNeedsNoProviderForIt() throws Exception {
        gemini.then(goodD01());
        live(Mode.RECORD_MISSING).extract("D01", d01);

        RecordedExtractor again = RecordedExtractor.live(CATALOG, catalogSha, store, Mode.RECORD_MISSING, listener -> {
            throw new AssertionError("no live executor may be created when a recording fits");
        });
        Outcome outcome = again.extract("D01", d01);

        assertThat(outcome.source()).isEqualTo(Source.REPLAYED);
        assertThat(gemini.requests()).isEqualTo(1);
        assertThat(store.attempts(D01_CALL)).containsExactly(1);
    }

    @Test
    void everyAttemptIsRecordedAndOnlyTheAcceptedOneIsSelected() throws Exception {
        gemini.then(Reply.of(503, "{\"error\": {\"message\": \"overloaded\"}}"))
                .then(new Reply(429, "{\"error\": {\"message\": \"quota\"}}".getBytes(StandardCharsets.UTF_8),
                        Map.of("Retry-After", "5")))
                .then(goodD01());

        Outcome outcome = live(Mode.RECORD_MISSING).extract("D01", d01);

        assertThat(outcome.attempt()).isEqualTo(3);
        assertThat(gemini.requests()).isEqualTo(3);
        assertThat(store.attempts(D01_CALL)).containsExactly(1, 2, 3);
        assertThat(status(1)).isEqualTo(503);
        assertThat(status(2)).isEqualTo(429);
        assertThat(store.attempt(D01_CALL, 2).exchange().response().orElseThrow().header("retry-after")).contains("5");
        assertThat(status(3)).isEqualTo(200);
        assertThat(store.selected(D01_CALL).orElseThrow().attempt()).isEqualTo("attempt-0003.json");
        assertThat(time.sleeps).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(5));
        assertThat(store.attempt(D01_CALL, 1).context().callId()).isEqualTo(D01_CALL);
    }

    @Test
    void aResponseThatCannotBeDecodedIsStillRecordedRawButNotSelected() throws Exception {
        gemini.then(Reply.of(200, "<html>proxy error</html>"));

        assertThatThrownBy(() -> live(Mode.RECORD_MISSING).extract("D01", d01)).isInstanceOf(ExtractionException.class);

        assertThat(store.attempts(D01_CALL)).containsExactly(1);
        assertThat(new String(store.attempt(D01_CALL, 1).exchange().response().orElseThrow().body(), StandardCharsets.UTF_8))
                .isEqualTo("<html>proxy error</html>");
        assertThat(callDir().resolve("selected.json")).doesNotExist();
    }

    @Test
    void anUnusableAnswerIsRecordedRetriedAndNotSelected() throws Exception {
        gemini.then(Reply.of(200, geminiBodyWithText("Sorry, I cannot help with that."))).then(goodD01());

        Outcome outcome = live(Mode.RECORD_MISSING).extract("D01", d01);

        assertThat(store.attempts(D01_CALL)).containsExactly(1, 2);
        assertThat(outcome.attempt()).isEqualTo(2);
        assertThat(store.selected(D01_CALL).orElseThrow().attempt()).isEqualTo("attempt-0002.json");
    }

    @Test
    void transportFailuresAreRecordedWithTheRequestAndTheError() throws Exception {
        LlmProvider unreachable = gemini.provider();
        gemini.close(); // connection refused from now on

        assertThatThrownBy(() -> RecordedExtractor.live(CATALOG, catalogSha, store, Mode.RECORD_MISSING,
                liveAgainst(unreachable)).extract("D01", d01)).isInstanceOf(ExtractionException.class);

        assertThat(store.attempts(D01_CALL)).containsExactly(1, 2, 3);
        RawExchange first = store.attempt(D01_CALL, 1).exchange();
        assertThat(first.response()).isEmpty();
        assertThat(first.transportError()).get().asString().startsWith("Gemini request failed");
        assertThat(first.request().body()).isNotEmpty();
        assertThat(callDir().resolve("selected.json")).doesNotExist();
    }

    @Test
    void theApiKeyIsInNoFixtureFileEvenWhenTheProviderEchoesIt() throws Exception {
        gemini.then(Reply.of(400, "{\"error\": {\"message\": \"bad key " + FakeGemini.FAKE_KEY + "\"}}"));

        assertThatThrownBy(() -> live(Mode.RECORD_MISSING).extract("D01", d01)).isInstanceOf(ExtractionException.class);

        String text = Files.readString(callDir().resolve("attempt-0001.json"));
        assertThat(text).doesNotContain(FakeGemini.FAKE_KEY).contains("bad key <REDACTED>");
        assertThat(store.attempt(D01_CALL, 1).exchange().request().headers().get("x-goog-api-key"))
                .containsExactly(RawExchange.REDACTED);
        try (Stream<Path> all = Files.walk(fixtures)) {
            for (Path f : all.filter(Files::isRegularFile).toList()) {
                assertThat(Files.readString(f)).as(f.toString()).doesNotContain(FakeGemini.FAKE_KEY);
            }
        }
    }

    @Test
    void theRecordedMetadataNamesProviderModelDocumentAndContract() throws Exception {
        gemini.then(goodD01());
        live(Mode.RECORD_MISSING).extract("D01", d01);

        RecordedAttempt a = store.attempt(D01_CALL, 1);
        assertThat(a.exchange().provider()).isEqualTo("gemini");
        assertThat(a.exchange().model()).isEqualTo("gemini-3.5-flash-lite");
        assertThat(a.context().documentId()).isEqualTo("D01");
        assertThat(a.context().documentSha256()).isEqualTo(Sha256.ofFile(ExtractionFixtures.REPO.resolve("documents/D01.txt")));
        assertThat(a.context().contractVersion()).isEqualTo("extract-1");
        assertThat(a.context().catalogSha256()).isEqualTo(catalogSha);
        assertThat(a.context().promptSha256()).hasSize(64);
    }

    // --- replay ---

    @Test
    void replayWithoutARecordingFailsAndNeverCallsAnything() {
        assertThatThrownBy(() -> replay().extractTo(out, "D01", d01))
                .isInstanceOfSatisfying(FixtureException.class, e ->
                        assertThat(e.problems()).containsExactly("no recording is selected for D01/extract"));
        assertThat(gemini.requests()).isZero();
        assertThat(out).doesNotExist();
    }

    @Test
    void aChangedDocumentIsRejectedByReplayAndGetsAFreshCallInRecordMissing() throws Exception {
        gemini.then(goodD01()).then(goodD01());
        live(Mode.RECORD_MISSING).extract("D01", d01);
        DocumentText edited = DocumentText.of(d01.text() + "\nAddendum: the reporter called back.\n");

        assertThatThrownBy(() -> replay().extract("D01", edited))
                .isInstanceOfSatisfying(FixtureException.class, e ->
                        assertThat(e.problems()).singleElement().asString().startsWith("the document changed since it was recorded"));

        Outcome fresh = live(Mode.RECORD_MISSING).extract("D01", edited);
        assertThat(fresh.source()).isEqualTo(Source.LIVE);
        assertThat(fresh.notes()).singleElement().asString().contains("the document changed");
        assertThat(gemini.requests()).isEqualTo(2);
        assertThat(store.selected(D01_CALL).orElseThrow().attempt()).isEqualTo("attempt-0002.json");
    }

    @Test
    void aRecordingForAnotherResponseContractIsRejected() throws Exception {
        gemini.then(goodD01());
        live(Mode.RECORD_MISSING).extract("D01", d01);
        RecordedAttempt good = store.attempt(D01_CALL, 1);
        CallContext old = new CallContext(D01_CALL, "D01", good.context().documentSha256(), "extract-0",
                good.context().catalogVersion(), catalogSha, good.context().promptSha256(), good.context().schemaSha256());
        store.select(D01_CALL, store.append(old, good.exchange()).number());

        assertThatThrownBy(() -> replay().extract("D01", d01))
                .isInstanceOfSatisfying(FixtureException.class, e -> assertThat(e.problems()).containsExactly(
                        "the recording answers response contract 'extract-0', this build expects 'extract-1'"));
    }

    @Test
    void aRecordingEditedAfterSelectionIsRejected() throws Exception {
        gemini.then(goodD01());
        live(Mode.RECORD_MISSING).extract("D01", d01);
        Path file = callDir().resolve("attempt-0001.json");
        Files.writeString(file, Files.readString(file).replace("\"status\": 200", "\"status\": 201"));

        assertThatThrownBy(() -> replay().extract("D01", d01))
                .isInstanceOfSatisfying(FixtureException.class, e -> assertThat(e.problems())
                        .containsExactly("attempt-0001.json changed after it was selected (SHA-256 differs)"));
    }

    @Test
    void theDecoderIsChosenByTheRecordedProviderNotTheConfiguration() throws Exception {
        gemini.then(goodD01());
        live(Mode.RECORD_MISSING).extract("D01", d01);
        RecordedAttempt good = store.attempt(D01_CALL, 1);
        RawExchange other = RawExchange.answered("other-provider", "x", good.exchange().request(),
                good.exchange().response().orElseThrow());
        store.select(D01_CALL, store.append(good.context(), other).number());

        assertThatThrownBy(() -> replay().extract("D01", d01))
                .isInstanceOfSatisfying(FixtureException.class, e ->
                        assertThat(e.problems()).containsExactly("no decoder for provider 'other-provider'"));
    }

    // --- catalog drift during replay ---

    @Test
    void replayUnderAChangedCatalogRechecksEveryValueAndCoversNewFieldsAsUnknown() throws Exception {
        gemini.then(goodD01());
        live(Mode.RECORD_MISSING).extract("D01", d01);
        gemini.close();

        ObjectNode json = ExtractionFixtures.catalogJson();
        json.put("catalog_version", "test-drift");
        ArrayNode fields = (ArrayNode) json.get("fields");
        for (JsonNode f : fields) {
            if (f.path("id").asText().equals("patient_age_years")) {
                ((ObjectNode) f.get("validation")).put("max", 50); // D01 records 54
            }
        }
        for (int i = 0; i < fields.size(); i++) {
            if (fields.get(i).path("id").asText().equals("country")) {
                fields.remove(i);
                break;
            }
        }
        fields.addObject().put("id", "patient_weight_kg").put("label", "Weight (kg)").put("section", "patient")
                .put("type", "number").put("guidance", "Body weight in kilograms.");
        FieldCatalog changed = ExtractionFixtures.catalog(json);

        Outcome outcome = RecordedExtractor.replay(changed, Sha256.of(json.toString()), store).extractTo(out, "D01", d01);

        assertThat(outcome.source()).isEqualTo(Source.REPLAYED);
        assertThat(outcome.notes()).anySatisfy(n -> assertThat(n).startsWith("the catalog changed since recording"));
        Map<String, FieldResult> result = outcome.result().assembly().output().cases().get(0).fields();
        assertThat(result.get("patient_age_years").status()).isEqualTo(FieldStatus.UNKNOWN);
        assertThat(result.get("patient_age_years").note()).isNotBlank();
        assertThat(result.get("patient_weight_kg").status()).isEqualTo(FieldStatus.UNKNOWN);
        assertThat(result.get("patient_weight_kg").note()).isEqualTo("The recorded response does not contain this field. It may have been added to the catalog after the response was recorded.");
        assertThat(result).doesNotContainKey("country");
        assertThat(result.get("patient_initials").status()).isEqualTo(FieldStatus.EXTRACTED);
        assertThat(OutputJson.readTree(Files.readAllBytes(out)).path("catalog_version").asText()).isEqualTo("test-drift");
    }

    // --- refresh ---

    @Test
    void refreshAlwaysCallsAndMovesTheSelectionOnlyAfterAcceptance() throws Exception {
        gemini.then(goodD01()).then(goodD01());
        live(Mode.RECORD_MISSING).extract("D01", d01);

        Outcome refreshed = live(Mode.REFRESH).extract("D01", d01);

        assertThat(refreshed.source()).isEqualTo(Source.LIVE);
        assertThat(refreshed.notes()).containsExactly("live call: refresh");
        assertThat(gemini.requests()).isEqualTo(2);
        assertThat(store.attempts(D01_CALL)).containsExactly(1, 2);
        assertThat(store.selected(D01_CALL).orElseThrow().attempt()).isEqualTo("attempt-0002.json");
    }

    @Test
    void aFailedRefreshKeepsTheSelectionAndThePreviousOutput() throws Exception {
        gemini.then(goodD01());
        live(Mode.RECORD_MISSING).extractTo(out, "D01", d01);
        byte[] validOutput = Files.readAllBytes(out);
        byte[] selectedBefore = Files.readAllBytes(callDir().resolve("selected.json"));
        gemini.always(Reply.of(503, "{\"error\": {\"message\": \"overloaded\"}}"));

        assertThatThrownBy(() -> live(Mode.REFRESH).extractTo(out, "D01", d01)).isInstanceOf(ExtractionException.class);

        assertThat(store.attempts(D01_CALL)).containsExactly(1, 2, 3, 4);
        assertThat(Files.readAllBytes(callDir().resolve("selected.json"))).isEqualTo(selectedBefore);
        assertThat(Files.readAllBytes(out)).isEqualTo(validOutput);
        assertThat(replay().extract("D01", d01).attempt()).isEqualTo(1);
    }

    @Test
    void aRefreshWhoseAnswerIsNeverUsableKeepsThePreviousOutput() throws Exception {
        gemini.then(goodD01());
        live(Mode.RECORD_MISSING).extractTo(out, "D01", d01);
        byte[] validOutput = Files.readAllBytes(out);
        gemini.always(Reply.of(200, geminiBodyWithText("{\"not\": \"the schema\"}")));

        assertThatThrownBy(() -> live(Mode.REFRESH).extractTo(out, "D01", d01))
                .isInstanceOfSatisfying(ExtractionException.class,
                        e -> assertThat(e.stage()).isEqualTo(ExtractionException.Stage.UNUSABLE_RESPONSE));

        assertThat(Files.readAllBytes(out)).isEqualTo(validOutput);
        assertThat(store.selected(D01_CALL).orElseThrow().attempt()).isEqualTo("attempt-0001.json");
    }

    @Test
    void replayCannotBeBuiltWithAProviderAndLiveCannotReplayOnly() {
        assertThat(replay().mode()).isEqualTo(Mode.REPLAY);
        assertThatThrownBy(() -> RecordedExtractor.live(CATALOG, catalogSha, store, Mode.REPLAY, liveAgainst(gemini.provider())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // --- helpers ---

    private int status(int attempt) throws FixtureException {
        return store.attempt(D01_CALL, attempt).exchange().response().orElseThrow().status();
    }

    /** A completed Gemini interaction whose output text is {@code text}. */
    private static String geminiBodyWithText(String text) {
        ObjectNode body = ExtractionFixtures.JSON.createObjectNode();
        body.put("status", "completed").put("model", "gemini-3.5-flash-lite");
        ObjectNode step = body.putArray("steps").addObject().put("type", "model_output");
        step.putArray("content").addObject().put("type", "text").put("text", text);
        return body.toString();
    }

    private static java.util.List<String> files(Path dir) throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            return s.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }
}
