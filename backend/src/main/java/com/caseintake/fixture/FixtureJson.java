package com.caseintake.fixture;

import com.caseintake.llm.RawExchange;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.core.util.Separators;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads and writes fixture files. The format is fixed and the output deterministic: the same attempt always gives
 * the same bytes (LF line ends, fixed key order, no timestamps of ours). HTTP bodies are kept byte for byte: as
 * text when they are valid UTF-8, otherwise as Base64.
 */
final class FixtureJson {

    static final String ATTEMPT_FORMAT = "case-intake-fixture-attempt/1";
    static final String SELECTED_FORMAT = "case-intake-fixture-selected/1";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ObjectWriter WRITER = JSON.writer(new DefaultPrettyPrinter(
            Separators.createDefaultInstance()
                    .withObjectFieldValueSpacing(Separators.Spacing.AFTER)
                    .withObjectEmptySeparator("")
                    .withArrayEmptySeparator(""))
            .withObjectIndenter(new DefaultIndenter("  ", "\n"))
            .withArrayIndenter(new DefaultIndenter("  ", "\n")));

    private FixtureJson() {
    }

    // --- attempt-NNNN.json ---

    static byte[] writeAttempt(RecordedAttempt attempt) {
        CallContext c = attempt.context();
        RawExchange x = attempt.exchange();
        ObjectNode root = JSON.createObjectNode();
        root.put("format", ATTEMPT_FORMAT);
        root.put("call_id", c.callId());
        root.put("attempt", attempt.number());
        root.put("provider", x.provider());
        root.put("model", x.model());
        root.put("contract_version", c.contractVersion());
        root.put("document_id", c.documentId());
        root.put("document_sha256", c.documentSha256());
        ObjectNode diagnostics = root.putObject("diagnostics");
        diagnostics.put("catalog_version", c.catalogVersion());
        diagnostics.put("catalog_sha256", c.catalogSha256());
        diagnostics.put("prompt_sha256", c.promptSha256());
        diagnostics.put("schema_sha256", c.schemaSha256());
        ObjectNode request = root.putObject("request");
        request.put("method", x.request().method());
        request.put("url", x.request().url());
        headers(request, x.request().headers());
        body(request, x.request().body());
        if (x.response().isPresent()) {
            RawExchange.Response r = x.response().get();
            ObjectNode response = root.putObject("response");
            response.put("status", r.status());
            headers(response, r.headers());
            body(response, r.body());
        } else {
            root.putNull("response");
        }
        root.put("transport_error", x.transportError().orElse(null));
        return write(root);
    }

    static RecordedAttempt readAttempt(byte[] bytes) throws IOException {
        JsonNode root = JSON.readTree(bytes);
        require(root != null && root.isObject(), "not a JSON object");
        require(ATTEMPT_FORMAT.equals(text(root, "format")), "format is not " + ATTEMPT_FORMAT);
        JsonNode d = root.path("diagnostics");
        CallContext context = new CallContext(text(root, "call_id"), text(root, "document_id"),
                text(root, "document_sha256"), text(root, "contract_version"), text(d, "catalog_version"),
                text(d, "catalog_sha256"), text(d, "prompt_sha256"), text(d, "schema_sha256"));
        JsonNode req = root.path("request");
        RawExchange.Request request = new RawExchange.Request(text(req, "method"), text(req, "url"), headers(req),
                body(req));
        JsonNode res = root.path("response");
        String provider = text(root, "provider");
        String model = text(root, "model");
        RawExchange exchange;
        if (res.isObject()) {
            require(res.path("status").isInt(), "response.status is not an integer");
            exchange = RawExchange.answered(provider, model, request,
                    new RawExchange.Response(res.get("status").intValue(), headers(res), body(res)));
        } else {
            exchange = RawExchange.unanswered(provider, model, request, text(root, "transport_error"));
        }
        require(root.path("attempt").isInt(), "attempt is not an integer");
        return new RecordedAttempt(root.get("attempt").intValue(), context, exchange);
    }

    // --- selected.json ---

    static byte[] writeSelected(SelectedPointer p) {
        ObjectNode root = JSON.createObjectNode();
        root.put("format", SELECTED_FORMAT);
        root.put("call_id", p.callId());
        root.put("attempt", p.attempt());
        root.put("attempt_sha256", p.attemptSha256());
        root.put("provider", p.provider());
        root.put("model", p.model());
        root.put("contract_version", p.contractVersion());
        root.put("document_sha256", p.documentSha256());
        return write(root);
    }

    static SelectedPointer readSelected(byte[] bytes) throws IOException {
        JsonNode root = JSON.readTree(bytes);
        require(root != null && root.isObject(), "not a JSON object");
        require(SELECTED_FORMAT.equals(text(root, "format")), "format is not " + SELECTED_FORMAT);
        return new SelectedPointer(text(root, "call_id"), text(root, "attempt"), text(root, "attempt_sha256"),
                text(root, "provider"), text(root, "model"), text(root, "contract_version"), text(root, "document_sha256"));
    }

    // --- helpers ---

    private static byte[] write(ObjectNode root) {
        try {
            return (WRITER.writeValueAsString(root) + "\n").getBytes(StandardCharsets.UTF_8);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void headers(ObjectNode parent, Map<String, List<String>> headers) {
        ObjectNode node = parent.putObject("headers");
        headers.forEach((name, values) -> {
            var array = node.putArray(name);
            values.forEach(array::add);
        });
    }

    private static Map<String, List<String>> headers(JsonNode parent) throws IOException {
        JsonNode node = parent.path("headers");
        require(node.isObject(), "headers is not an object");
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> e : node.properties()) {
            require(e.getValue().isArray(), "header " + e.getKey() + " is not an array");
            List<String> values = new ArrayList<>();
            for (JsonNode v : e.getValue()) {
                require(v.isTextual(), "header " + e.getKey() + " has a non-text value");
                values.add(v.textValue());
            }
            headers.put(e.getKey(), values);
        }
        return headers;
    }

    private static void body(ObjectNode parent, byte[] body) {
        Optional<String> text = utf8(body);
        parent.put("body_encoding", text.isPresent() ? "utf-8" : "base64");
        parent.put("body", text.orElseGet(() -> Base64.getEncoder().encodeToString(body)));
    }

    private static byte[] body(JsonNode parent) throws IOException {
        String body = text(parent, "body");
        return switch (text(parent, "body_encoding")) {
            case "utf-8" -> body.getBytes(StandardCharsets.UTF_8);
            case "base64" -> Base64.getDecoder().decode(body);
            default -> throw new IOException("body_encoding must be utf-8 or base64");
        };
    }

    private static Optional<String> utf8(byte[] bytes) {
        try {
            return Optional.of(StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString());
        } catch (CharacterCodingException e) {
            return Optional.empty();
        }
    }

    private static String text(JsonNode parent, String field) throws IOException {
        JsonNode node = parent.get(field);
        require(node != null && node.isTextual(), field + " is missing or not text");
        return node.textValue();
    }

    private static void require(boolean condition, String problem) throws IOException {
        if (!condition) {
            throw new IOException(problem);
        }
    }
}
