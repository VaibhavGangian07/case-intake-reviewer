package com.caseintake.extraction;

import com.caseintake.extraction.DocumentExtractor.ExtractionResult;
import com.caseintake.extraction.ExtractionException.Stage;
import com.caseintake.llm.ApiKey;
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
import java.util.ArrayList;
import java.util.List;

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
}
