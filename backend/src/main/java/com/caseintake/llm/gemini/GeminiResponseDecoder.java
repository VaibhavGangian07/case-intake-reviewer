package com.caseintake.llm.gemini;

import com.caseintake.llm.ModelCallException;
import com.caseintake.llm.ModelCallException.Kind;
import com.caseintake.llm.ModelResponse;
import com.caseintake.llm.RawExchange;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;

/**
 * Turns an Interactions API HTTP response into a {@link ModelResponse} or a {@link ModelCallException}. It needs
 * only the status, the body and the {@code Retry-After} header, so recorded exchanges decode exactly as live ones.
 *
 * <p>A successful interaction looks like this (as recorded by the spike):
 * <pre>
 * {"status": "completed", "model": "gemini-3.5-flash-lite", "usage": {...},
 *  "steps": [{"type": "thought", "signature": "..."},
 *            {"type": "model_output", "content": [{"type": "text", "text": "{...json...}"}]}]}
 * </pre>
 * Only {@code model_output} steps count, and in them only {@code text} blocks, joined in order. Thought steps
 * and other block types are ignored. Any status other than {@code completed} is a failure, never a partial answer.
 */
public final class GeminiResponseDecoder {

    static final String PROVIDER = "gemini";
    private static final String COMPLETED = "completed";
    private static final String MODEL_OUTPUT = "model_output";
    private static final String TEXT = "text";
    /** At most this much of an error message from the provider goes into an exception. */
    private static final int MAX_ERROR_DETAIL = 300;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private GeminiResponseDecoder() {
    }

    /** Decodes a raw exchange, live or recorded. */
    public static ModelResponse decode(RawExchange exchange) throws ModelCallException {
        if (exchange.response().isEmpty()) {
            throw new ModelCallException(Kind.TRANSPORT, exchange.transportError().orElse("no response"));
        }
        RawExchange.Response response = exchange.response().get();
        return decode(response.status(), response.body(), response.header("Retry-After"));
    }

    /**
     * @param retryAfter the {@code Retry-After} header, if any
     */
    public static ModelResponse decode(int httpStatus, byte[] body, Optional<String> retryAfter)
            throws ModelCallException {
        if (httpStatus != 200) {
            throw httpError(httpStatus, body, retryAfter);
        }
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (IOException e) {
            throw new ModelCallException(Kind.MALFORMED_RESPONSE, "Gemini returned HTTP 200 with a body that is not JSON",
                    httpStatus, null, e);
        }
        if (root == null || !root.isObject()) {
            throw new ModelCallException(Kind.MALFORMED_RESPONSE, "Gemini returned HTTP 200 with a body that is not a JSON object");
        }
        String status = root.path("status").asText("");
        if (!COMPLETED.equals(status)) {
            // The tokens were spent even though the answer is unusable: keep the usage for the budget.
            throw new ModelCallException(Kind.INCOMPLETE, "Gemini interaction status is '" + status + "', not '"
                    + COMPLETED + "'" + incompleteDetail(root), httpStatus, null, usage(root.path("usage")), null);
        }
        JsonNode steps = root.get("steps");
        if (steps == null || !steps.isArray()) {
            throw new ModelCallException(Kind.MALFORMED_RESPONSE, "Gemini response has no steps array");
        }
        StringBuilder text = new StringBuilder();
        for (JsonNode step : steps) {
            if (!MODEL_OUTPUT.equals(step.path("type").asText())) {
                continue;
            }
            for (JsonNode block : step.path("content")) {
                if (TEXT.equals(block.path("type").asText()) && block.path("text").isTextual()) {
                    text.append(block.get("text").textValue());
                }
            }
        }
        if (text.toString().isBlank()) {
            throw new ModelCallException(Kind.EMPTY_OUTPUT, "Gemini completed the interaction without output text");
        }
        String model = root.path("model").isTextual() ? root.get("model").textValue() : "unknown";
        return new ModelResponse(PROVIDER, model, text.toString(), usage(root.path("usage")));
    }

    private static ModelCallException httpError(int status, byte[] body, Optional<String> retryAfterHeader) {
        Kind kind = switch (status) {
            case 429 -> Kind.RATE_LIMITED;
            case 401, 403 -> Kind.AUTHENTICATION;
            default -> status >= 500 ? Kind.PROVIDER_ERROR : Kind.REJECTED;
        };
        Duration retryAfter = retryAfterHeader.flatMap(GeminiResponseDecoder::seconds).orElse(null);
        return new ModelCallException(kind, "Gemini returned HTTP " + status + errorDetail(body), status, retryAfter, null);
    }

    /** {@code ": STATUS: message"} from Google's error body {@code {"error": {"status", "message"}}}, if present. */
    private static String errorDetail(byte[] body) {
        try {
            JsonNode error = JSON.readTree(body).path("error");
            String status = error.path("status").asText("");
            String message = error.path("message").asText("");
            String detail = (status + (status.isEmpty() || message.isEmpty() ? "" : ": ") + message).strip();
            if (detail.isEmpty()) return "";
            return " (" + (detail.length() > MAX_ERROR_DETAIL ? detail.substring(0, MAX_ERROR_DETAIL) + "..." : detail) + ")";
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    private static String incompleteDetail(JsonNode root) {
        JsonNode outputTokens = root.path("usage").path("total_output_tokens");
        return outputTokens.isNumber() ? " after " + outputTokens.asInt() + " output tokens" : "";
    }

    private static ModelResponse.Usage usage(JsonNode usage) {
        return new ModelResponse.Usage(integer(usage, "total_input_tokens"), integer(usage, "total_output_tokens"),
                integer(usage, "total_thought_tokens"));
    }

    private static Integer integer(JsonNode parent, String name) {
        JsonNode n = parent.get(name);
        return n != null && n.canConvertToInt() && n.isIntegralNumber() ? n.intValue() : null;
    }

    /** Retry-After as delay-seconds; the HTTP-date form is not used by this API and is ignored. */
    private static Optional<Duration> seconds(String header) {
        try {
            long s = Long.parseLong(header.strip());
            return s >= 0 ? Optional.of(Duration.ofSeconds(s)) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
