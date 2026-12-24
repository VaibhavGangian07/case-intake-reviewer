package com.caseintake.llm.gemini;

import com.caseintake.llm.ApiKey;
import com.caseintake.llm.LlmProvider;
import com.caseintake.llm.ModelCallException;
import com.caseintake.llm.ModelCallException.Kind;
import com.caseintake.llm.ModelRequest;
import com.caseintake.llm.ModelResponse;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;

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
        HttpRequest httpRequest = HttpRequest.newBuilder(settings.endpoint())
                .timeout(settings.requestTimeout())
                .header("Content-Type", "application/json")
                .header("Api-Revision", settings.apiRevision())
                .header("x-goog-api-key", apiKey.value())
                .POST(HttpRequest.BodyPublishers.ofByteArray(encoder.encode(request)))
                .build();
        HttpResponse<byte[]> response;
        try {
            response = http.send(httpRequest, HttpResponse.BodyHandlers.ofByteArray());
        } catch (HttpTimeoutException e) {
            throw transport("Gemini did not answer within " + settings.requestTimeout().toMillis() + " ms");
        } catch (IOException e) {
            throw transport("Gemini request failed: " + e.getClass().getSimpleName() + " " + apiKey.redact(String.valueOf(e.getMessage())));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw transport("Gemini request was interrupted");
        }
        try {
            return GeminiResponseDecoder.decode(response.statusCode(), response.body(),
                    response.headers().firstValue("Retry-After"));
        } catch (ModelCallException e) {
            throw redacted(e);
        }
    }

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
