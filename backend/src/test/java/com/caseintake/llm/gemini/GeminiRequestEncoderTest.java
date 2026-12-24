package com.caseintake.llm.gemini;

import com.caseintake.extraction.ExtractionFixtures;
import com.caseintake.extraction.ExtractionPrompt;
import com.caseintake.llm.ModelRequest;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GeminiRequestEncoderTest {

    private final ModelRequest request = ExtractionPrompt.request(ExtractionFixtures.CATALOG, "D01", ExtractionFixtures.document("D01"));
    private final JsonNode body = new GeminiRequestEncoder(GeminiSettings.defaults()).body(request);

    @Test
    void hasExactlyTheSpikesTopLevelShape() {
        assertThat(iterable(body)).containsExactly("model", "system_instruction", "input", "response_format",
                "generation_config", "store");
        assertThat(body.get("model").asText()).isEqualTo("gemini-3.5-flash-lite");
        assertThat(body.get("store").booleanValue()).isFalse();
    }

    @Test
    void asksForSchemaConstrainedJson() {
        JsonNode format = body.get("response_format");
        assertThat(format.get("type").asText()).isEqualTo("text");
        assertThat(format.get("mime_type").asText()).isEqualTo("application/json");
        assertThat(format.get("schema")).isEqualTo(request.responseSchema());
    }

    @Test
    void usesMinimalThinkingAndNoTemperature() {
        JsonNode config = body.get("generation_config");
        assertThat(iterable(config)).containsExactly("thinking_level", "max_output_tokens");
        assertThat(config.get("thinking_level").asText()).isEqualTo("minimal");
        assertThat(config.get("max_output_tokens").asInt()).isEqualTo(ExtractionPrompt.MAX_OUTPUT_TOKENS);
        assertThat(body.toString()).doesNotContain("temperature");
    }

    @Test
    void carriesTheInstructionAndInputUnchanged() {
        assertThat(body.get("system_instruction").asText()).isEqualTo(request.systemInstruction());
        assertThat(body.get("input").asText()).isEqualTo(request.input());
    }

    @Test
    void encodesDeterministically() {
        GeminiRequestEncoder encoder = new GeminiRequestEncoder(GeminiSettings.defaults());
        assertThat(encoder.encode(request)).isEqualTo(encoder.encode(request));
    }

    private static List<String> iterable(JsonNode node) {
        List<String> names = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
