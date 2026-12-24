package com.caseintake.llm.gemini;

import com.caseintake.extraction.ExtractionFixtures;
import com.caseintake.extraction.ExtractionPrompt;
import com.caseintake.llm.ApiKey;
import com.caseintake.llm.CallAttempt;
import com.caseintake.llm.CallPolicy;
import com.caseintake.llm.FakeTime;
import com.caseintake.llm.ModelCallExecutor;
import com.caseintake.llm.ModelCallException;
import com.caseintake.llm.ModelCallException.Kind;
import com.caseintake.llm.ModelRequest;
import com.caseintake.llm.ModelResponse;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The real provider over real HTTP, against a local server that plays Gemini. No network beyond loopback and no
 * real key: the server answers with the recorded D01 body or with the error under test.
 */
class GeminiInteractionsProviderHttpTest {

    private static final String FAKE_KEY = "fake-key-for-tests-0123";
    private static final String PATH = "/v1beta/interactions";

    private HttpServer server;
    private final List<Recorded> received = new CopyOnWriteArrayList<>();
    private volatile Reply reply;
    /** Replies used one per request, in order, before {@link #reply}. */
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();

    record Recorded(String method, String path, String query, Map<String, List<String>> headers, byte[] body) {
    }

    record Reply(int status, byte[] body, Map<String, String> headers, long delayMs) {
        static Reply of(int status, String body) {
            return new Reply(status, body.getBytes(StandardCharsets.UTF_8), Map.of(), 0);
        }
    }

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext(PATH, this::handle);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        received.add(new Recorded(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                exchange.getRequestURI().getQuery(), Map.copyOf(exchange.getRequestHeaders()),
                exchange.getRequestBody().readAllBytes()));
        Reply queued = replies.poll();
        Reply r = queued != null ? queued : reply;
        try {
            Thread.sleep(r.delayMs());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        r.headers().forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
        exchange.sendResponseHeaders(r.status(), r.body().length == 0 ? -1 : r.body().length);
        if (r.body().length > 0) exchange.getResponseBody().write(r.body());
        exchange.close();
    }

    private GeminiInteractionsProvider provider(Duration timeout) {
        URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + PATH);
        return new GeminiInteractionsProvider(GeminiSettings.defaults().withEndpoint(endpoint).withRequestTimeout(timeout),
                ApiKey.fromEnvironment("GEMINI_API_KEY", name -> FAKE_KEY));
    }

    private static ModelRequest request() {
        return ExtractionPrompt.request(ExtractionFixtures.CATALOG, "D01", ExtractionFixtures.document("D01"));
    }

    @Test
    void sendsOnePostWithTheKeyInAHeaderAndReturnsTheAnswer() throws Exception {
        reply = new Reply(200, ExtractionFixtures.recordedD01ResponseBody(), Map.of(), 0);
        ModelRequest request = request();

        ModelResponse response = provider(Duration.ofSeconds(10)).complete(request);

        assertThat(response.text()).isEqualTo(ExtractionFixtures.recordedD01Response().text());
        assertThat(received).hasSize(1);
        Recorded r = received.get(0);
        assertThat(r.method()).isEqualTo("POST");
        assertThat(r.path()).isEqualTo(PATH);
        assertThat(r.query()).isNull();
        assertThat(header(r, "x-goog-api-key")).isEqualTo(FAKE_KEY);
        assertThat(header(r, "Api-Revision")).isEqualTo("2026-05-20");
        assertThat(header(r, "Content-Type")).isEqualTo("application/json");
        assertThat(r.body()).isEqualTo(new GeminiRequestEncoder(GeminiSettings.defaults()).encode(request));
        assertThat(new String(r.body(), StandardCharsets.UTF_8)).doesNotContain(FAKE_KEY);
    }

    @Test
    void anHttpErrorIsOneCallAndNoRetry() {
        reply = Reply.of(500, "{\"error\": {\"status\": \"INTERNAL\", \"message\": \"boom\"}}");
        assertThatThrownBy(() -> provider(Duration.ofSeconds(10)).complete(request()))
                .isInstanceOfSatisfying(ModelCallException.class, e -> assertThat(e.kind()).isEqualTo(Kind.PROVIDER_ERROR));
        assertThat(received).hasSize(1);
    }

    @Test
    void rateLimitIsReportedWithRetryAfterAndNotRetried() {
        reply = new Reply(429, "{\"error\": {\"status\": \"RESOURCE_EXHAUSTED\"}}".getBytes(StandardCharsets.UTF_8),
                Map.of("Retry-After", "30"), 0);
        assertThatThrownBy(() -> provider(Duration.ofSeconds(10)).complete(request()))
                .isInstanceOfSatisfying(ModelCallException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.RATE_LIMITED);
                    assertThat(e.retryAfter()).contains(Duration.ofSeconds(30));
                });
        assertThat(received).hasSize(1);
    }

    @Test
    void anErrorMessageThatEchoesTheKeyIsRedacted() {
        reply = Reply.of(400, "{\"error\": {\"status\": \"INVALID_ARGUMENT\", \"message\": \"API key " + FAKE_KEY + " not valid\"}}");
        assertThatThrownBy(() -> provider(Duration.ofSeconds(10)).complete(request()))
                .isInstanceOfSatisfying(ModelCallException.class, e -> {
                    assertThat(e.getMessage()).doesNotContain(FAKE_KEY).contains("<REDACTED>");
                    assertThat(e.getCause()).isNull();
                });
    }

    @Test
    void aMalformedBodyIsAFailure() {
        reply = Reply.of(200, "{\"status\": \"completed\", \"steps\": \"oops\"}");
        assertThatThrownBy(() -> provider(Duration.ofSeconds(10)).complete(request()))
                .isInstanceOfSatisfying(ModelCallException.class, e -> assertThat(e.kind()).isEqualTo(Kind.MALFORMED_RESPONSE));
    }

    @Test
    void aSlowServerTimesOut() {
        reply = new Reply(200, ExtractionFixtures.recordedD01ResponseBody(), Map.of(), 2_000);
        assertThatThrownBy(() -> provider(Duration.ofMillis(300)).complete(request()))
                .isInstanceOfSatisfying(ModelCallException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.TRANSPORT);
                    assertThat(e.getMessage()).contains("300 ms");
                });
    }

    @Test
    void anUnreachableServerIsATransportFailure() {
        int port = server.getAddress().getPort();
        server.stop(0);
        URI endpoint = URI.create("http://127.0.0.1:" + port + PATH);
        var provider = new GeminiInteractionsProvider(GeminiSettings.defaults().withEndpoint(endpoint),
                ApiKey.fromEnvironment("K", name -> FAKE_KEY));
        assertThatThrownBy(() -> provider.complete(request()))
                .isInstanceOfSatisfying(ModelCallException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.TRANSPORT);
                    assertThat(e.getMessage()).doesNotContain(FAKE_KEY);
                });
    }

    @Test
    void describesItselfWithoutTheKey() {
        assertThat(provider(Duration.ofSeconds(1)).toString()).doesNotContain(FAKE_KEY).contains("gemini-3.5-flash-lite");
        assertThat(provider(Duration.ofSeconds(1)).name()).isEqualTo("gemini");
    }

    private static String header(Recorded r, String name) {
        return r.headers().entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                .map(e -> e.getValue().get(0)).findFirst().orElse(null);
    }

    // --- through the call policy: each retry is one more real HTTP request, and never more ---

    private static final CallPolicy POLICY = new CallPolicy(3, Duration.ofSeconds(2), 4, Duration.ofSeconds(60),
            Duration.ofSeconds(120));

    private ModelCallExecutor executor(FakeTime time, List<CallAttempt> attempts) {
        return new ModelCallExecutor(provider(Duration.ofSeconds(10)), POLICY, null, null, time, time, attempts::add);
    }

    private static String text(ModelResponse r) {
        return r.text();
    }

    @Test
    void a429WithRetryAfterIsWaitedOutAndRetriedOnce() throws Exception {
        replies.add(new Reply(429, "{\"error\": {\"message\": \"quota\"}}".getBytes(StandardCharsets.UTF_8),
                Map.of("Retry-After", "7"), 0));
        reply = new Reply(200, ExtractionFixtures.recordedD01ResponseBody(), Map.of(), 0);
        FakeTime time = new FakeTime();
        List<CallAttempt> attempts = new java.util.ArrayList<>();

        String answer = executor(time, attempts).execute("D01/extract", request(), GeminiInteractionsProviderHttpTest::text);

        assertThat(answer).isEqualTo(ExtractionFixtures.recordedD01Response().text());
        assertThat(received).hasSize(2);
        assertThat(received.get(0).body()).isEqualTo(received.get(1).body());
        assertThat(time.sleeps).containsExactly(Duration.ofSeconds(7));
        assertThat(attempts).extracting(CallAttempt::number).containsExactly(1, 2);
        assertThat(attempts.get(0).failure()).get().satisfies(e -> {
            assertThat(e.httpStatus()).contains(429);
            assertThat(e.getMessage()).doesNotContain(FAKE_KEY);
        });
    }

    @Test
    void repeated5xxStopsAtTheAttemptLimit() {
        reply = Reply.of(503, "{\"error\": {\"message\": \"overloaded\"}}");
        FakeTime time = new FakeTime();

        assertThatThrownBy(() -> executor(time, new java.util.ArrayList<>()).execute("D01/extract", request(),
                GeminiInteractionsProviderHttpTest::text))
                .isInstanceOfSatisfying(ModelCallException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.PROVIDER_ERROR);
                    assertThat(e.getMessage()).contains("gave up after 3 attempts").doesNotContain(FAKE_KEY);
                });
        assertThat(received).hasSize(3);
        assertThat(time.sleeps).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(8));
    }

    @Test
    void aRejectedKeyIsOneRequestOnly() {
        reply = Reply.of(401, "{\"error\": {\"message\": \"API key not valid\"}}");
        FakeTime time = new FakeTime();

        assertThatThrownBy(() -> executor(time, new java.util.ArrayList<>()).execute("D01/extract", request(),
                GeminiInteractionsProviderHttpTest::text))
                .isInstanceOfSatisfying(ModelCallException.class, e -> assertThat(e.kind()).isEqualTo(Kind.AUTHENTICATION));
        assertThat(received).hasSize(1);
        assertThat(time.sleeps).isEmpty();
    }
}
