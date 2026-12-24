package com.caseintake.fixture;

import com.caseintake.llm.RawExchange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FixtureStoreTest {

    @TempDir
    Path root;

    static final CallContext CONTEXT = new CallContext("D01/extract", "D01", "a".repeat(64), "extract-1", "1.0",
            "b".repeat(64), "c".repeat(64), "d".repeat(64));

    static RawExchange exchange(int status, byte[] body) {
        var request = new RawExchange.Request("POST", "http://127.0.0.1/v1beta/interactions",
                Map.of("Content-Type", List.of("application/json"), "x-goog-api-key", List.of(RawExchange.REDACTED)),
                "{\"model\":\"m\"}".getBytes(StandardCharsets.UTF_8));
        return RawExchange.answered("gemini", "gemini-3.5-flash-lite", request,
                new RawExchange.Response(status, Map.of("Content-Type", List.of("application/json")), body));
    }

    @Test
    void attemptsAreNumberedInOrderUnderTheCallsDirectory() throws Exception {
        FixtureStore store = new FixtureStore(root);
        assertThat(store.append(CONTEXT, exchange(503, new byte[0])).number()).isEqualTo(1);
        assertThat(store.append(CONTEXT, exchange(200, "{}".getBytes(StandardCharsets.UTF_8))).number()).isEqualTo(2);
        assertThat(store.attempts("D01/extract")).containsExactly(1, 2);
        assertThat(root.resolve("D01/extract/attempt-0001.json")).exists();
        assertThat(root.resolve("D01/extract/attempt-0002.json")).exists();
    }

    @Test
    void anEarlierAttemptIsNeverOverwrittenEvenAcrossRuns() throws Exception {
        new FixtureStore(root).append(CONTEXT, exchange(503, new byte[0]));
        byte[] first = Files.readAllBytes(root.resolve("D01/extract/attempt-0001.json"));

        RecordedAttempt next = new FixtureStore(root).append(CONTEXT, exchange(200, "{}".getBytes(StandardCharsets.UTF_8)));

        assertThat(next.number()).isEqualTo(2);
        assertThat(Files.readAllBytes(root.resolve("D01/extract/attempt-0001.json"))).isEqualTo(first);
    }

    @Test
    void aTemporaryFileLeftByACrashIsIgnored() throws Exception {
        FixtureStore store = new FixtureStore(root);
        store.append(CONTEXT, exchange(200, "{}".getBytes(StandardCharsets.UTF_8)));
        Files.writeString(root.resolve("D01/extract/.attempt-0002.json.123.tmp"), "{\"half\": ");

        assertThat(store.attempts("D01/extract")).containsExactly(1);
        assertThat(store.append(CONTEXT, exchange(200, "{}".getBytes(StandardCharsets.UTF_8))).number()).isEqualTo(2);
        assertThat(store.attempt("D01/extract", 2).exchange().response()).isPresent();
    }

    @Test
    void anAttemptReadsBackExactlyIncludingABodyThatIsNotUtf8() throws Exception {
        byte[] binary = {(byte) 0xff, (byte) 0xfe, 0x00, 'x'};
        FixtureStore store = new FixtureStore(root);
        store.append(CONTEXT, exchange(502, binary));

        RecordedAttempt read = store.attempt("D01/extract", 1);

        assertThat(read.context()).isEqualTo(CONTEXT);
        assertThat(read.exchange().response().orElseThrow().body()).isEqualTo(binary);
        assertThat(read.exchange().response().orElseThrow().status()).isEqualTo(502);
        assertThat(read.exchange().request().headers()).containsKeys("content-type", "x-goog-api-key");
        assertThat(Files.readString(root.resolve("D01/extract/attempt-0001.json"))).contains("\"body_encoding\": \"base64\"");
    }

    @Test
    void aTransportFailureIsRecordedWithoutAResponse() throws Exception {
        var request = exchange(200, new byte[0]).request();
        FixtureStore store = new FixtureStore(root);
        store.append(CONTEXT, RawExchange.unanswered("gemini", "m", request, "Gemini request failed: ConnectException"));

        RecordedAttempt read = store.attempt("D01/extract", 1);
        assertThat(read.exchange().response()).isEmpty();
        assertThat(read.exchange().transportError()).contains("Gemini request failed: ConnectException");
    }

    @Test
    void theSameAttemptIsAlwaysTheSameBytesWithLfAndNoTimestamps() {
        RecordedAttempt attempt = new RecordedAttempt(1, CONTEXT, exchange(200, "{\"a\": 1}".getBytes(StandardCharsets.UTF_8)));
        byte[] once = FixtureJson.writeAttempt(attempt);
        byte[] again = FixtureJson.writeAttempt(attempt);
        String text = new String(once, StandardCharsets.UTF_8);

        assertThat(once).isEqualTo(again);
        assertThat(text).doesNotContain("\r").endsWith("}\n");
        assertThat(text).doesNotContainIgnoringCase("time").doesNotContainIgnoringCase("date");
    }

    @Test
    void selectingPinsTheAttemptsHash() throws Exception {
        FixtureStore store = new FixtureStore(root);
        store.append(CONTEXT, exchange(200, "{}".getBytes(StandardCharsets.UTF_8)));

        SelectedPointer pointer = store.select("D01/extract", 1);

        assertThat(pointer.attempt()).isEqualTo("attempt-0001.json");
        assertThat(pointer.attemptSha256()).isEqualTo(Sha256.of(store.attemptBytes("D01/extract", 1)));
        assertThat(store.selected("D01/extract")).contains(pointer);
        assertThat(store.selected("D02/extract")).isEmpty();
    }

    @Test
    void callIdsCannotLeaveTheFixtureDirectory() {
        FixtureStore store = new FixtureStore(root);
        for (String bad : List.of("../D01/extract", "D01/../../x", "D01", "/etc/extract", "D01/Extract")) {
            assertThatThrownBy(() -> store.directory(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void aDamagedSelectedFileIsReportedNotIgnored() throws Exception {
        Files.createDirectories(root.resolve("D01/extract"));
        Files.writeString(root.resolve("D01/extract/selected.json"), "{\"format\": \"something else\"}");
        assertThatThrownBy(() -> new FixtureStore(root).selected("D01/extract"))
                .isInstanceOfSatisfying(FixtureException.class, e -> assertThat(e.getMessage()).contains("selected.json cannot be read"));
    }

    @Test
    void theRecorderRefusesAnExchangeOfACallItWasNotToldAbout() {
        FixtureRecorder recorder = new FixtureRecorder(new FixtureStore(root));
        assertThatThrownBy(() -> recorder.exchangeCompleted("D01/extract", 1, null, exchange(200, new byte[0])))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("not begun");
        assertThat(root.resolve("D01")).doesNotExist();
    }
}
