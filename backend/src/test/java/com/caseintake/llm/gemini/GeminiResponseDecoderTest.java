package com.caseintake.llm.gemini;

import com.caseintake.extraction.ExtractionFixtures;
import com.caseintake.llm.ModelCallException;
import com.caseintake.llm.ModelCallException.Kind;
import com.caseintake.llm.ModelResponse;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiResponseDecoderTest {

    @Test
    void decodesTheRecordedD01Response() throws Exception {
        ModelResponse r = GeminiResponseDecoder.decode(200, ExtractionFixtures.recordedD01ResponseBody(), Optional.empty());

        assertThat(r.provider()).isEqualTo("gemini");
        assertThat(r.model()).isEqualTo("gemini-3.5-flash-lite");
        assertThat(r.qualifiedModel()).isEqualTo("gemini/gemini-3.5-flash-lite");
        assertThat(r.text()).startsWith("{").contains("\"candidates\"").contains("\"identity_quote\"");
        assertThat(r.usage()).isEqualTo(new ModelResponse.Usage(773, 1450, 0));
    }

    @Test
    void ignoresThoughtStepsAndNonTextBlocksAndJoinsTextInOrder() throws Exception {
        String body = """
                {"status": "completed", "model": "m", "steps": [
                  {"type": "thought", "signature": "abc", "content": [{"type": "text", "text": "NOT OUTPUT"}]},
                  {"type": "model_output", "content": [{"type": "text", "text": "{\\"a\\":"},
                                                       {"type": "image", "data": "..."},
                                                       {"type": "text", "text": " 1}"}]},
                  {"type": "tool_call", "content": [{"type": "text", "text": "NOR THIS"}]}]}""";
        ModelResponse r = decode(200, body);
        assertThat(r.text()).isEqualTo("{\"a\": 1}");
        assertThat(r.usage()).isEqualTo(ModelResponse.Usage.UNKNOWN);
    }

    @Test
    void joinsSeveralModelOutputSteps() throws Exception {
        String body = """
                {"status": "completed", "model": "m", "steps": [
                  {"type": "model_output", "content": [{"type": "text", "text": "[1,"}]},
                  {"type": "model_output", "content": [{"type": "text", "text": "2]"}]}]}""";
        assertThat(decode(200, body).text()).isEqualTo("[1,2]");
    }

    @Test
    void anIncompleteInteractionIsAFailureNotAPartialAnswer() {
        String body = """
                {"status": "incomplete", "usage": {"total_output_tokens": 16384}, "steps": [
                  {"type": "model_output", "content": [{"type": "text", "text": "{\\"cand"}]}]}""";
        assertThatThrownBy(() -> decode(200, body)).isInstanceOfSatisfying(ModelCallException.class, e -> {
            assertThat(e.kind()).isEqualTo(Kind.INCOMPLETE);
            assertThat(e.getMessage()).contains("'incomplete'").contains("16384 output tokens");
            // The tokens were spent: the usage travels with the failure so the daily budget can count it.
            assertThat(e.usage()).get().extracting(ModelResponse.Usage::outputTokens).isEqualTo(16384);
        });
    }

    @Test
    void anyOtherStatusIsAFailure() {
        assertKind(200, "{\"status\": \"failed\", \"steps\": []}", Kind.INCOMPLETE);
        assertKind(200, "{\"steps\": []}", Kind.INCOMPLETE);
    }

    @Test
    void noOutputTextIsAFailure() {
        assertKind(200, "{\"status\": \"completed\", \"steps\": [{\"type\": \"thought\", \"signature\": \"x\"}]}", Kind.EMPTY_OUTPUT);
        assertKind(200, "{\"status\": \"completed\", \"steps\": [{\"type\": \"model_output\", \"content\": [{\"type\": \"text\", \"text\": \"  \"}]}]}", Kind.EMPTY_OUTPUT);
    }

    @Test
    void aBodyThatIsNotTheResponseFormatIsMalformed() {
        assertKind(200, "<html>proxy error</html>", Kind.MALFORMED_RESPONSE);
        assertKind(200, "[1, 2]", Kind.MALFORMED_RESPONSE);
        assertKind(200, "{\"status\": \"completed\"}", Kind.MALFORMED_RESPONSE);
        assertKind(200, "", Kind.MALFORMED_RESPONSE);
    }

    @Test
    void mapsHttpErrorsWithGooglesErrorDetail() {
        String error = "{\"error\": {\"code\": 400, \"status\": \"INVALID_ARGUMENT\", \"message\": \"schema too deep\"}}";
        assertThatThrownBy(() -> decode(400, error)).isInstanceOfSatisfying(ModelCallException.class, e -> {
            assertThat(e.kind()).isEqualTo(Kind.REJECTED);
            assertThat(e.httpStatus()).contains(400);
            assertThat(e.getMessage()).isEqualTo("Gemini returned HTTP 400 (INVALID_ARGUMENT: schema too deep)");
        });
        assertKind(401, error, Kind.AUTHENTICATION);
        assertKind(403, "{}", Kind.AUTHENTICATION);
        assertKind(404, "not json", Kind.REJECTED);
        assertKind(500, "", Kind.PROVIDER_ERROR);
        assertKind(503, error, Kind.PROVIDER_ERROR);
    }

    @Test
    void rateLimitCarriesRetryAfter() {
        assertThatThrownBy(() -> GeminiResponseDecoder.decode(429,
                "{\"error\": {\"status\": \"RESOURCE_EXHAUSTED\", \"message\": \"quota\"}}".getBytes(StandardCharsets.UTF_8),
                Optional.of("17")))
                .isInstanceOfSatisfying(ModelCallException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.RATE_LIMITED);
                    assertThat(e.retryAfter()).contains(Duration.ofSeconds(17));
                    assertThat(e.getMessage()).contains("RESOURCE_EXHAUSTED");
                });
        assertThatThrownBy(() -> GeminiResponseDecoder.decode(429, new byte[0], Optional.of("soon")))
                .isInstanceOfSatisfying(ModelCallException.class, e -> assertThat(e.retryAfter()).isEmpty());
    }

    @Test
    void longErrorMessagesAreCut() {
        String error = "{\"error\": {\"message\": \"" + "x".repeat(1000) + "\"}}";
        assertThatThrownBy(() -> decode(400, error)).isInstanceOfSatisfying(ModelCallException.class,
                e -> assertThat(e.getMessage().length()).isLessThan(400));
    }

    private static ModelResponse decode(int status, String body) throws ModelCallException {
        return GeminiResponseDecoder.decode(status, body.getBytes(StandardCharsets.UTF_8), Optional.empty());
    }

    private static void assertKind(int status, String body, Kind kind) {
        assertThatThrownBy(() -> decode(status, body)).isInstanceOfSatisfying(ModelCallException.class,
                e -> assertThat(e.kind()).as(body).isEqualTo(kind));
    }
}
