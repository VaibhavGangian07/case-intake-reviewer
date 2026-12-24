package com.caseintake.fixture;

import com.caseintake.llm.ApiKey;
import com.caseintake.llm.gemini.GeminiInteractionsProvider;
import com.caseintake.llm.gemini.GeminiSettings;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A local HTTP server that plays Gemini, for the real {@link GeminiInteractionsProvider}: loopback only, a fake
 * key, and a count of every request it received, so tests can prove how many calls were made.
 */
public final class FakeGemini implements AutoCloseable {

    public static final String FAKE_KEY = "fake-key-for-fixture-tests-9876";
    private static final String PATH = "/v1beta/interactions";

    public record Reply(int status, byte[] body, Map<String, String> headers) {
        public static Reply of(int status, String body) {
            return new Reply(status, body.getBytes(StandardCharsets.UTF_8), Map.of());
        }

        public static Reply of(int status, byte[] body) {
            return new Reply(status, body, Map.of());
        }
    }

    private final HttpServer server;
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private final AtomicInteger requests = new AtomicInteger();
    private volatile Reply fallback = Reply.of(500, "{\"error\": {\"message\": \"no reply scripted\"}}");

    public FakeGemini() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext(PATH, this::handle);
        server.start();
    }

    /** Replies used once each, in order. */
    public FakeGemini then(Reply reply) {
        replies.add(reply);
        return this;
    }

    /** The reply once the queue is empty. */
    public FakeGemini always(Reply reply) {
        fallback = reply;
        return this;
    }

    public int requests() {
        return requests.get();
    }

    public GeminiInteractionsProvider provider() {
        URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + PATH);
        return new GeminiInteractionsProvider(GeminiSettings.defaults().withEndpoint(endpoint)
                .withRequestTimeout(Duration.ofSeconds(10)), ApiKey.fromEnvironment("GEMINI_API_KEY", n -> FAKE_KEY));
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.incrementAndGet();
        exchange.getRequestBody().readAllBytes();
        Reply queued = replies.poll();
        Reply r = queued != null ? queued : fallback;
        r.headers().forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
        exchange.sendResponseHeaders(r.status(), r.body().length == 0 ? -1 : r.body().length);
        if (r.body().length > 0) exchange.getResponseBody().write(r.body());
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
