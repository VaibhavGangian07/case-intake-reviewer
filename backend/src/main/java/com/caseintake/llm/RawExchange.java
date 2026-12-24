package com.caseintake.llm;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * One HTTP exchange with a provider exactly as it went over the wire, before any decoding, with credentials
 * already removed. This is what fixtures record and what replay decodes again. Header names are lower case.
 *
 * @param provider       the provider that sent it, e.g. {@code gemini}; selects the decoder on replay
 * @param model          the model that was requested
 * @param response       empty if no HTTP response arrived (a transport failure)
 * @param transportError why no response arrived; empty when one did
 */
public record RawExchange(String provider, String model, Request request, Optional<Response> response,
                          Optional<String> transportError) {

    public static final String REDACTED = "<REDACTED>";

    public RawExchange {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(response, "response");
        Objects.requireNonNull(transportError, "transportError");
        if (response.isPresent() == transportError.isPresent()) {
            throw new IllegalArgumentException("an exchange has either a response or a transport error");
        }
    }

    public static RawExchange answered(String provider, String model, Request request, Response response) {
        return new RawExchange(provider, model, request, Optional.of(response), Optional.empty());
    }

    public static RawExchange unanswered(String provider, String model, Request request, String transportError) {
        return new RawExchange(provider, model, request, Optional.empty(), Optional.of(transportError));
    }

    public record Request(String method, String url, Map<String, List<String>> headers, byte[] body) {
        public Request {
            headers = sortedHeaders(headers);
            body = body.clone();
        }

        @Override
        public byte[] body() {
            return body.clone();
        }
    }

    public record Response(int status, Map<String, List<String>> headers, byte[] body) {
        public Response {
            headers = sortedHeaders(headers);
            body = body.clone();
        }

        @Override
        public byte[] body() {
            return body.clone();
        }

        public Optional<String> header(String name) {
            List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
            return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.get(0));
        }
    }

    /** Lower-case names in a fixed order, so the same exchange is always written the same way. */
    private static SortedMap<String, List<String>> sortedHeaders(Map<String, List<String>> headers) {
        TreeMap<String, List<String>> sorted = new TreeMap<>();
        headers.forEach((name, values) -> sorted.merge(name.toLowerCase(Locale.ROOT), List.copyOf(values),
                (a, b) -> {
                    var all = new java.util.ArrayList<>(a);
                    all.addAll(b);
                    return List.copyOf(all);
                }));
        return Collections.unmodifiableSortedMap(sorted);
    }
}
