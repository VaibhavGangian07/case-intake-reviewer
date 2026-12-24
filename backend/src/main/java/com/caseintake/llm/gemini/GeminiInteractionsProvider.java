package com.caseintake.llm.gemini;

import com.caseintake.llm.ApiKey;
import com.caseintake.llm.ExchangeObserver;
import com.caseintake.llm.LlmProvider;
import com.caseintake.llm.ModelCallException;
import com.caseintake.llm.ModelCallException.Kind;
import com.caseintake.llm.ModelRequest;
import com.caseintake.llm.ModelResponse;
import com.caseintake.llm.RawExchange;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Google Gemini through the Interactions API, with the JDK {@link HttpClient}. One {@link #complete} is one POST;
 * there is no retry. The key goes in the {@code x-goog-api-key} header, never in the URL, and is removed from
 * every message this class produces.
 */
public final class GeminiInteractionsProvider implements LlmProvider {

    private final GeminiSettings settings;
    private final ApiKey apiKey;
    private final HttpClient http;
    private final GeminiRequestEncoder encoder;

    public GeminiInteractionsProvider(GeminiSettings settings, ApiKey apiKey) {
        this.settings = settings;
        this.apiKey = apiKey;
        this.http = HttpClient.newBuilder().connectTimeout(settings.connectTimeout()).build();
        this.encoder = new GeminiRequestEncoder(settings);
    }

    /** The default settings, with the key from {@value GeminiSettings#API_KEY_VARIABLE}. */
    public static GeminiInteractionsProvider fromEnvironment() {
        return new GeminiInteractionsProvider(GeminiSettings.defaults(), ApiKey.fromEnvironment(GeminiSettings.API_KEY_VARIABLE));
    }

    @Override
    public String name() {
        return GeminiResponseDecoder.PROVIDER;
    }

    @Override
    public String model() {
        return settings.model();
    }

    @Override
    public ModelResponse complete(ModelRequest request) throws ModelCallException {
        return complete(request, ExchangeObserver.NONE);
    }

    /**
     * One POST. The raw exchange, with the key already replaced by {@value RawExchange#REDACTED}, goes to the
     * observer before the response is decoded; decoding uses the same {@link GeminiResponseDecoder} as replay.
     */
    @Override
    public ModelResponse complete(ModelRequest request, ExchangeObserver observer) throws ModelCallException {
        byte[] body = encoder.encode(request);
        HttpRequest httpRequest = HttpRequest.newBuilder(settings.endpoint())
                .timeout(settings.requestTimeout())
                .header("Content-Type", "application/json")
                .header("Api-Revision", settings.apiRevision())
                .header("x-goog-api-key", apiKey.value())
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        RawExchange.Request sent = new RawExchange.Request("POST", apiKey.redact(settings.endpoint().toString()),
                redactedHeaders(httpRequest.headers().map()), body);
        HttpResponse<byte[]> response;
        try {
            response = http.send(httpRequest, HttpResponse.BodyHandlers.ofByteArray());
        } catch (HttpTimeoutException e) {
            throw transport(sent, observer, "Gemini did not answer within " + settings.requestTimeout().toMillis() + " ms");
        } catch (IOException e) {
            throw transport(sent, observer,
                    "Gemini request failed: " + e.getClass().getSimpleName() + " " + apiKey.redact(String.valueOf(e.getMessage())));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw transport(sent, observer, "Gemini request was interrupted");
        }
        RawExchange exchange = RawExchange.answered(name(), model(), sent, new RawExchange.Response(response.statusCode(),
                redactedHeaders(response.headers().map()), redactedBody(response.body())));
        observer.exchangeCompleted(exchange);
        try {
            return GeminiResponseDecoder.decode(exchange);
        } catch (ModelCallException e) {
            throw redacted(e);
        }
    }

    private ModelCallException transport(RawExchange.Request sent, ExchangeObserver observer, String message) {
        observer.exchangeCompleted(RawExchange.unanswered(name(), model(), sent, message));
        return transport(message);
    }

    /** Credential headers are replaced; any other value that contains the key has the key replaced. */
    private Map<String, List<String>> redactedHeaders(Map<String, List<String>> headers) {
        Map<String, List<String>> safe = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        headers.forEach((name, values) -> safe.put(name, CREDENTIAL_HEADERS.contains(name.toLowerCase(Locale.ROOT))
                ? List.of(RawExchange.REDACTED)
                : values.stream().map(apiKey::redact).toList()));
        return safe;
    }

    /** The body as received, unless it echoes the key: then the key is replaced. */
    private byte[] redactedBody(byte[] body) {
        String text = new String(body, StandardCharsets.UTF_8);
        return text.contains(apiKey.value()) ? apiKey.redact(text).getBytes(StandardCharsets.UTF_8) : body;
    }

    private static final Set<String> CREDENTIAL_HEADERS = Set.of("x-goog-api-key", "authorization", "proxy-authorization",
            "cookie", "set-cookie");

    /** No cause is attached: its message or stack could echo request details. */
    private static ModelCallException transport(String message) {
        return new ModelCallException(Kind.TRANSPORT, message, null, null, null);
    }

    private ModelCallException redacted(ModelCallException e) {
        String safe = apiKey.redact(e.getMessage());
        if (safe.equals(e.getMessage())) {
            return e;
        }
        return new ModelCallException(e.kind(), safe, e.httpStatus().orElse(null), e.retryAfter().orElse(null),
                e.usage().orElse(null), null);
    }

    @Override
    public String toString() {
        return "GeminiInteractionsProvider[" + settings.model() + " at " + settings.endpoint() + "]";
    }
}
