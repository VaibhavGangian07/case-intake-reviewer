package com.caseintake.extraction;

import com.caseintake.extraction.DocumentExtractor.ExtractionResult;
import com.caseintake.extraction.ExtractionException.Stage;
import com.caseintake.llm.ApiKey;
import com.caseintake.llm.CallAttempt;
import com.caseintake.llm.CallPolicy;
import com.caseintake.llm.FakeTime;
import com.caseintake.llm.ModelCallExecutor;
import com.caseintake.llm.LlmProvider;
import com.caseintake.llm.ModelCallException;
import com.caseintake.llm.ModelCallException.Kind;
import com.caseintake.llm.ModelRequest;
import com.caseintake.llm.ModelResponse;
import com.caseintake.llm.gemini.GeminiInteractionsProvider;
import com.caseintake.llm.gemini.GeminiSettings;
import com.caseintake.output.FieldStatus;
import com.caseintake.output.OutputJson;
import com.caseintake.output.OutputValidator;
import com.caseintake.provenance.DocumentText;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import static com.caseintake.extraction.ExtractionFixtures.CATALOG;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentExtractorTest {

    private final DocumentText d01 = ExtractionFixtures.document("D01");

    /** A provider that answers with a fixed text, or fails, and remembers what it was asked. */
    static final class FakeProvider implements LlmProvider {
        final List<ModelRequest> requests = new ArrayList<>();
        private final String text;
        private final ModelCallException failure;

        FakeProvider(String text) {
            this.text = text;
            this.failure = null;
        }

        FakeProvider(ModelCallException failure) {
            this.text = null;
            this.failure = failure;
        }

        @Override
        public String name() {
            return "fake";
        }

        @Override
        public String model() {
            return "fake-1";
        }

        @Override
        public ModelResponse complete(ModelRequest request) throws ModelCallException {
            requests.add(request);
            if (failure != null) throw failure;
            return new ModelResponse("fake", "fake-1", text, ModelResponse.Usage.UNKNOWN);
        }
    }

    @Test
    void extractsADocumentWithOneCallAndAValidOutput() throws Exception {
        FakeProvider provider = new FakeProvider(ExtractionFixtures.recordedD01Response().text());
        ExtractionResult r = new DocumentExtractor(CATALOG, provider).extract("D01", d01);

        assertThat(provider.requests).singleElement().isEqualTo(ExtractionPrompt.request(CATALOG, "D01", d01));
        assertThat(r.assembly().output().model()).isEqualTo("fake/fake-1");
        assertThat(r.assembly().output().cases()).hasSize(1);
        assertThat(OutputValidator.validate(r.assembly().output(), CATALOG, d01)).isEmpty();
    }

    @Test
    void aFailedCallIsAFailureNeverAnEmptyResult() {
        FakeProvider provider = new FakeProvider(new ModelCallException(Kind.RATE_LIMITED, "Gemini returned HTTP 429"));
        assertThatThrownBy(() -> new DocumentExtractor(CATALOG, provider).extract("D01", d01))
                .isInstanceOfSatisfying(ExtractionException.class, e -> {
                    assertThat(e.stage()).isEqualTo(Stage.MODEL_CALL);
                    assertThat(e.getMessage()).isEqualTo("D01: the model call failed: Gemini returned HTTP 429");
                    assertThat(e.getCause()).isInstanceOf(ModelCallException.class);
                });
        assertThat(provider.requests).hasSize(1);
    }

    @Test
    void anUnusableAnswerIsAFailureNeverAnEmptyResult() {
        for (String text : List.of("I could not find a case.", "{\"candidates\": []}", "{\"document_assessment\": {\"readable\": true, \"note\": \"\"}}")) {
            assertThatThrownBy(() -> new DocumentExtractor(CATALOG, new FakeProvider(text)).extract("D01", d01))
                    .as(text)
                    .isInstanceOfSatisfying(ExtractionException.class, e -> assertThat(e.stage()).isEqualTo(Stage.UNUSABLE_RESPONSE));
        }
    }

    @Test
    void anAnswerWithNoCandidatesIsAResultWithNoCase() throws Exception {
        String text = "{\"document_assessment\": {\"readable\": true, \"note\": \"product complaint\"}, \"candidates\": []}";
        ExtractionResult r = new DocumentExtractor(CATALOG, new FakeProvider(text)).extract("D01", d01);
        assertThat(r.assembly().output().cases()).isEmpty();
        assertThat(r.assembly().output().flags()).containsExactly("no_adverse_event");
    }

    @Test
    void processingARecordedAnswerNeedsNoProvider() throws Exception {
        DocumentExtractor extractor = new DocumentExtractor(CATALOG, new FakeProvider(new ModelCallException(Kind.TRANSPORT, "offline")));
        ExtractionResult r = extractor.process("D01", d01, extractor.request("D01", d01), ExtractionFixtures.recordedD01Response());
        assertThat(r.assembly().output().model()).isEqualTo("gemini/gemini-3.5-flash-lite");
        assertThat(r.assembly().output().cases()).hasSize(1);
    }

    /** The whole chain, with the real Gemini provider over HTTP to a local server that returns the recorded body. */
    @Test
    void endToEndOverHttpFromTheRecordedGeminiResponse() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        byte[] body = ExtractionFixtures.recordedD01ResponseBody();
        server.createContext("/v1beta/interactions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta/interactions");
            LlmProvider gemini = new GeminiInteractionsProvider(GeminiSettings.defaults().withEndpoint(endpoint),
                    ApiKey.fromEnvironment("GEMINI_API_KEY", name -> "fake-key"));

            ExtractionResult r = new DocumentExtractor(CATALOG, gemini).extract("D01", d01);

            var out = r.assembly().output();
            assertThat(out.documentId()).isEqualTo("D01");
            assertThat(out.model()).isEqualTo("gemini/gemini-3.5-flash-lite");
            assertThat(out.cases()).hasSize(1);
            assertThat(out.cases().get(0).fields().values()).allMatch(f -> f.status() == FieldStatus.EXTRACTED);
            assertThat(OutputValidator.validate(OutputJson.readTree(OutputJson.write(out)), CATALOG, d01)).isEmpty();
        } finally {
            server.stop(0);
        }
    }

    // --- with the call policy: whole-answer problems may be retried, field problems never ---

    /** Answers with the given texts in turn, one per call. */
    static final class SequenceProvider implements LlmProvider {
        final List<ModelRequest> requests = new ArrayList<>();
        private final Deque<String> texts;

        SequenceProvider(String... texts) {
            this.texts = new ArrayDeque<>(List.of(texts));
        }

        @Override
        public String name() {
            return "fake";
        }

        @Override
        public String model() {
            return "fake-1";
        }

        @Override
        public ModelResponse complete(ModelRequest request) {
            requests.add(request);
            return new ModelResponse("fake", "fake-1", texts.remove(), ModelResponse.Usage.UNKNOWN);
        }
    }

    private static final CallPolicy THREE_ATTEMPTS = new CallPolicy(3, Duration.ofSeconds(2), 4, Duration.ofSeconds(60),
            Duration.ofSeconds(120));

    private DocumentExtractor withRetries(LlmProvider provider, List<CallAttempt> attempts) {
        FakeTime time = new FakeTime();
        return new DocumentExtractor(CATALOG, new ModelCallExecutor(provider, THREE_ATTEMPTS, null, null, time, time,
                attempts::add));
    }

    @Test
    void anAnswerThatIsNotTheSchemasJsonIsRetriedWithTheSameRequest() throws Exception {
        SequenceProvider provider = new SequenceProvider("```json\n{}\n```", ExtractionFixtures.recordedD01Response().text());
        List<CallAttempt> attempts = new ArrayList<>();

        ExtractionResult r = withRetries(provider, attempts).extract("D01", d01);

        assertThat(r.assembly().output().cases()).hasSize(1);
        assertThat(provider.requests).hasSize(2);
        assertThat(provider.requests.get(1)).isEqualTo(provider.requests.get(0));
        assertThat(attempts).extracting(CallAttempt::callId).containsOnly("D01/extract");
        assertThat(attempts).extracting(CallAttempt::outcome)
                .containsExactly(CallAttempt.Outcome.REJECTED, CallAttempt.Outcome.SUCCEEDED);
    }

    @Test
    void anAnswerThatStaysUnusableFailsAfterTheLastAttempt() {
        SequenceProvider provider = new SequenceProvider("no", "still no", "never");
        assertThatThrownBy(() -> withRetries(provider, new ArrayList<>()).extract("D01", d01))
                .isInstanceOfSatisfying(ExtractionException.class, e -> {
                    assertThat(e.stage()).isEqualTo(Stage.UNUSABLE_RESPONSE);
                    assertThat(e.getMessage()).contains("gave up after 3 attempts");
                });
        assertThat(provider.requests).hasSize(3);
    }

    @Test
    void aFieldWhoseQuoteIsNotInTheDocumentIsUnknownNotARetry() throws Exception {
        ObjectNode answer = ExtractionFixtures.recordedD01Answer();
        ObjectNode fields = (ObjectNode) answer.path("candidates").path(0).path("fields");
        String fieldId = null;
        for (Map.Entry<String, com.fasterxml.jackson.databind.JsonNode> f : fields.properties()) {
            if (f.getValue().path("status").asText().equals("extracted")) {
                fieldId = f.getKey();
                break;
            }
        }
        assertThat(fieldId).isNotNull();
        ((ObjectNode) fields.get(fieldId)).putArray("quotes").add("words that appear nowhere in the document");
        SequenceProvider provider = new SequenceProvider(answer.toString());

        ExtractionResult r = withRetries(provider, new ArrayList<>()).extract("D01", d01);

        assertThat(provider.requests).hasSize(1);
        assertThat(r.assembly().output().cases().get(0).fields().get(fieldId).status()).isEqualTo(FieldStatus.UNKNOWN);
    }

    @Test
    void theCallIdNamesTheDocumentAndTheStep() {
        assertThat(DocumentExtractor.callId("D01")).isEqualTo("D01/extract");
    }
}
