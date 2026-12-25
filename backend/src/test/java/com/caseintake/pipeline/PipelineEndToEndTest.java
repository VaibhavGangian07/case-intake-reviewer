package com.caseintake.pipeline;

import com.caseintake.catalog.CatalogLoader;
import com.caseintake.catalog.FieldCatalog;
import com.caseintake.extraction.ExtractionFixtures;
import com.caseintake.fixture.FakeGemini;
import com.caseintake.fixture.FakeGemini.Reply;
import com.caseintake.llm.FakeTime;
import com.caseintake.llm.ModelResponse;
import com.caseintake.output.OutputSchemaValidator;
import com.caseintake.output.OutputValidator;
import com.caseintake.provenance.DocumentText;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PreDestroy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The {@code pipeline} command end to end and offline: the real launcher, Spring context, {@code LlmProviderFactory},
 * executor, rate limiter, token budget, fixtures and extraction. Only two things are replaced: the live provider
 * talks to a loopback {@link FakeGemini}, and time is a {@link FakeTime}, so waits are checked, never slept.
 *
 * <p>The repository is a temporary copy: D01's text under the ids D01, D02 and D03 (so the recorded D01 answer
 * fits each), a stretch S01 with the same text, a PDF-only S03, and the supplied catalog.
 */
class PipelineEndToEndTest {

    static FakeGemini gemini;
    static FakeTime time;
    static boolean contextClosed;

    /** The live provider is the loopback fake; time is fake. Every live-mode test uses this. */
    @Configuration(proxyBeanMethods = false)
    static class FakeGeminiAndTime {
        @Bean
        @Primary
        LiveProviderSource fakeGeminiSource() {
            return () -> gemini.provider();
        }

        @Bean
        @Primary
        FakeTime fakeTime() {
            return time;
        }

        @Bean
        Object closeWatcher() {
            return new Object() {
                @PreDestroy
                void closed() {
                    contextClosed = true;
                }
            };
        }
    }

    /** A provider source that must never be used: proves a run made no live call and read no key. */
    @Configuration(proxyBeanMethods = false)
    static class NoProviderAllowed {
        @Bean
        @Primary
        LiveProviderSource forbidden() {
            return () -> {
                throw new AssertionError("this run must not create a live provider");
            };
        }
    }

    /** As if GEMINI_API_KEY were not set. */
    @Configuration(proxyBeanMethods = false)
    static class NoKey {
        @Bean
        @Primary
        LiveProviderSource noKey() {
            return () -> {
                throw new IllegalStateException("GEMINI_API_KEY is not set");
            };
        }

        @Bean
        @Primary
        FakeTime fakeTime() {
            return time;
        }
    }

    @TempDir
    Path root;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @BeforeEach
    void setUp() throws IOException {
        gemini = new FakeGemini();
        time = new FakeTime();
        contextClosed = false;
        String d01 = Files.readString(ExtractionFixtures.REPO.resolve("documents/D01.txt"));
        Files.createDirectories(root.resolve("documents/stretch"));
        Files.createDirectories(root.resolve("catalog"));
        for (String id : List.of("D01", "D02", "D03")) {
            Files.writeString(root.resolve("documents/" + id + ".txt"), d01);
        }
        Files.writeString(root.resolve("documents/stretch/S01.txt"), d01);
        Files.write(root.resolve("documents/stretch/S03.pdf"), new byte[]{'%', 'P', 'D', 'F'});
        Files.copy(ExtractionFixtures.REPO.resolve("catalog/field_catalog.json"), root.resolve("catalog/field_catalog.json"));
    }

    @AfterEach
    void tearDown() {
        gemini.close();
    }

    private int pipeline(Class<?> config, String... args) {
        List<String> all = new ArrayList<>(List.of("--root=" + root));
        all.addAll(List.of(args));
        return PipelineLauncher.launch(all.toArray(String[]::new), new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), config);
    }

    private int live(String... args) {
        return pipeline(FakeGeminiAndTime.class, args);
    }

    private static Reply goodAnswer() {
        return Reply.of(200, ExtractionFixtures.recordedD01ResponseBody());
    }

    private String stderr() {
        return err.toString(StandardCharsets.UTF_8);
    }

    private String stdout() {
        return out.toString(StandardCharsets.UTF_8);
    }

    // --- modes ---

    @Test
    void theDefaultIsReplayAndWithoutFixturesEveryDocumentFailsWithoutACall() {
        int code = pipeline(NoProviderAllowed.class);

        assertThat(code).isEqualTo(PipelineLauncher.EXIT_FAILED);
        assertThat(root.resolve("out")).doesNotExist();
        assertThat(stderr()).contains("pipeline (replay): 0 ok, 3 failed").contains("no recording is selected for D01/extract");
        assertThat(json("out-meta/D01.json").path("status").asText()).isEqualTo("failed");
        assertThat(json("out-meta/D01.json").path("output_written").asBoolean()).isFalse();
        assertThat(gemini.requests()).isZero();
    }

    @Test
    void recordMissingCallsOncePerDocumentThenReplayRebuildsTheSameOutputOffline() throws Exception {
        gemini.always(goodAnswer());

        assertThat(live("--mode=record-missing")).isEqualTo(PipelineLauncher.EXIT_OK);
        assertThat(gemini.requests()).isEqualTo(3);
        assertThat(outputs()).containsExactly("D01.json", "D02.json", "D03.json");
        assertThat(files("fixtures/D02/extract")).containsExactly("attempt-0001.json", "selected.json");
        assertThat(json("out-meta/D02.json").path("source").asText()).isEqualTo("live");
        byte[] d01Output = Files.readAllBytes(root.resolve("out/D01.json"));
        assertThat(stdout()).contains("pipeline (record-missing): 3 ok, 0 failed");

        assertThat(pipeline(NoProviderAllowed.class, "--mode=replay")).isEqualTo(PipelineLauncher.EXIT_OK);
        assertThat(gemini.requests()).isEqualTo(3);
        assertThat(Files.readAllBytes(root.resolve("out/D01.json"))).isEqualTo(d01Output);
        assertThat(json("out-meta/D01.json").path("source").asText()).isEqualTo("replayed");
        assertThat(json("out-meta/D01.json").path("fixture").asText()).isEqualTo("D01/extract/attempt-0001.json");
    }

    @Test
    void recordMissingOnlyCallsForADocumentThatChangedAndStillReprocessesTheRest() throws Exception {
        gemini.always(goodAnswer());
        live("--mode=record-missing");
        Files.writeString(root.resolve("documents/D02.txt"), Files.readString(root.resolve("documents/D02.txt")) + "\nFollow-up: none.\n");

        assertThat(live("--mode=record-missing")).isEqualTo(PipelineLauncher.EXIT_OK);

        assertThat(gemini.requests()).isEqualTo(4);
        assertThat(json("out-meta/D01.json").path("source").asText()).isEqualTo("replayed");
        assertThat(json("out-meta/D03.json").path("source").asText()).isEqualTo("replayed");
        assertThat(json("out-meta/D02.json").path("source").asText()).isEqualTo("live");
        assertThat(json("out-meta/D02.json").path("fixture").asText()).isEqualTo("D02/extract/attempt-0002.json");
        assertThat(json("out-meta/D02.json").path("notes").get(0).asText()).contains("the document changed");
    }

    @Test
    void refreshCallsForEveryDocumentAndSelectsTheNewAttempts() throws Exception {
        gemini.always(goodAnswer());
        live("--mode=record-missing");

        assertThat(live("--mode=refresh")).isEqualTo(PipelineLauncher.EXIT_OK);

        assertThat(gemini.requests()).isEqualTo(6);
        assertThat(json("fixtures/D03/extract/selected.json").path("attempt").asText()).isEqualTo("attempt-0002.json");
    }

    // --- selection ---

    @Test
    void onlyProcessesTheNamedDocuments() throws Exception {
        gemini.always(goodAnswer());

        assertThat(live("--mode=record-missing", "--only=D02")).isEqualTo(PipelineLauncher.EXIT_OK);

        assertThat(outputs()).containsExactly("D02.json");
        assertThat(gemini.requests()).isEqualTo(1);
    }

    @Test
    void onlyFindsAStretchDocumentWithoutIncludeStretch() throws Exception {
        gemini.always(goodAnswer());
        assertThat(live("--mode=record-missing", "--only=S01")).isEqualTo(PipelineLauncher.EXIT_OK);
        assertThat(outputs()).containsExactly("S01.json");
    }

    @Test
    void anUnknownDocumentIdIsAUsageError() {
        assertThat(pipeline(NoProviderAllowed.class, "--only=D09")).isEqualTo(PipelineLauncher.EXIT_USAGE);
        assertThat(stderr()).contains("--only: no document D09");
        assertThat(root.resolve("out")).doesNotExist();
    }

    @Test
    void includeStretchAddsTextStretchDocumentsAndFlagsThePdfOnlyOneWithoutACall() throws Exception {
        gemini.always(goodAnswer());

        assertThat(live("--mode=record-missing", "--include-stretch")).isEqualTo(PipelineLauncher.EXIT_OK);

        assertThat(outputs()).containsExactly("D01.json", "D02.json", "D03.json", "S01.json", "S03.json");
        assertThat(gemini.requests()).isEqualTo(4);
        assertThat(files("fixtures")).doesNotContain("S03");
        assertThat(stdout()).contains("5 ok, 0 failed, 1 unsupported").contains("S03  OK  -")
                .contains("note: " + PipelineService.UNSUPPORTED_NOTE);
        assertUnsupportedOutput("S03");
    }

    @Test
    void aDocumentWithoutTextIsFlaggedUnsupportedInStrictReplayWithoutAModelOrAFixture() throws Exception {
        assertThat(pipeline(NoProviderAllowed.class, "--only=S03")).isEqualTo(PipelineLauncher.EXIT_OK);

        assertThat(outputs()).containsExactly("S03.json");
        assertThat(root.resolve("fixtures")).doesNotExist();
        assertUnsupportedOutput("S03");
        JsonNode meta = json("out-meta/S03.json");
        assertThat(meta.path("status").asText()).isEqualTo("ok");
        assertThat(meta.path("source").isNull()).isTrue();
        assertThat(meta.path("notes").get(0).asText()).isEqualTo(PipelineService.UNSUPPORTED_NOTE);
    }

    @Test
    void aCoreDocumentWithoutTextIsFlaggedUnsupportedInTheDefaultRun() throws Exception {
        Files.write(root.resolve("documents/D04.pdf"), new byte[]{'%', 'P', 'D', 'F'});
        gemini.always(goodAnswer());

        assertThat(live("--mode=record-missing")).isEqualTo(PipelineLauncher.EXIT_OK);

        assertThat(outputs()).containsExactly("D01.json", "D02.json", "D03.json", "D04.json");
        assertThat(gemini.requests()).isEqualTo(3);
        assertUnsupportedOutput("D04");
    }

    /** {@code unsupported_format}, no cases, no model, and valid against the schema and the output contract. */
    private void assertUnsupportedOutput(String id) throws Exception {
        JsonNode output = json("out/" + id + ".json");
        assertThat(output.path("document_id").asText()).isEqualTo(id);
        assertThat(output.path("flags")).extracting(JsonNode::asText).containsExactly("unsupported_format");
        assertThat(output.path("cases").isArray()).isTrue();
        assertThat(output.path("cases")).isEmpty();
        assertThat(output.has("model")).isFalse();
        assertThat(OutputSchemaValidator.validate(output)).isEmpty();
        FieldCatalog catalog = CatalogLoader.load(root.resolve("catalog/field_catalog.json"));
        assertThat(output.path("catalog_version").asText()).isEqualTo(catalog.version());
        assertThat(OutputValidator.validate(output, catalog, DocumentText.of(""))).isEmpty();
    }

    @Test
    void everyRunComparesAllOutputsAndWritesDuplicatesJson() throws Exception {
        // D01, D02 and D03 are the same text with the same answer: the same case, reported three times.
        gemini.always(goodAnswer());
        assertThat(live("--mode=record-missing")).isEqualTo(PipelineLauncher.EXIT_OK);

        JsonNode duplicates = json("out/duplicates.json");
        assertThat(com.caseintake.duplicates.DuplicateDetector.problems(duplicates)).isEmpty();
        assertThat(duplicates.get("groups")).singleElement().satisfies(g -> {
            assertThat(g.get("document_ids")).extracting(JsonNode::asText).containsExactly("D01", "D02", "D03");
            assertThat(g.get("reason").asText()).contains("same patient (").contains("same suspect drug (");
        });
        assertThat(stdout()).contains("duplicates: 1 group among 3 outputs, written to out/duplicates.json");

        // A run over one document still compares it with the others, and replay rewrites the file byte for byte.
        byte[] before = Files.readAllBytes(root.resolve("out/duplicates.json"));
        assertThat(pipeline(NoProviderAllowed.class, "--only=D02")).isEqualTo(PipelineLauncher.EXIT_OK);
        assertThat(Files.readAllBytes(root.resolve("out/duplicates.json"))).isEqualTo(before);
    }

    @Test
    void stretchDocumentsAreLeftOutByDefault() throws Exception {
        gemini.always(goodAnswer());
        live("--mode=record-missing");
        assertThat(outputs()).doesNotContain("S01.json");
    }

    // --- limits and retries through the real pipeline ---

    @Test
    void theConfiguredRequestsPerMinuteLimitPacesTheRun() {
        gemini.always(goodAnswer());

        assertThat(live("--mode=record-missing", "--app.llm.limits.requests-per-minute=2")).isEqualTo(PipelineLauncher.EXIT_OK);

        assertThat(gemini.requests()).isEqualTo(3);
        assertThat(time.sleeps).containsExactly(Duration.ofSeconds(60)); // the third call waits for a free slot
    }

    @Test
    void theConfiguredDailyTokenBudgetStopsFurtherCalls() throws Exception {
        gemini.always(goodAnswer());
        ModelResponse.Usage usage = ExtractionFixtures.recordedD01Response().usage();
        long perCall = usage.inputTokens() + usage.outputTokens() + usage.thoughtTokens();

        int code = live("--mode=record-missing", "--app.llm.limits.tokens-per-day=" + (2 * perCall));

        assertThat(code).isEqualTo(PipelineLauncher.EXIT_FAILED);
        assertThat(gemini.requests()).isEqualTo(2);
        assertThat(outputs()).containsExactly("D01.json", "D02.json");
        assertThat(json("out-meta/D03.json").path("problems").get(0).asText()).contains("daily token budget");
        assertThat(files("fixtures")).containsExactly("D01", "D02");
    }

    @Test
    void theConfiguredRetryPolicyRetriesAServerError() throws Exception {
        gemini.then(Reply.of(503, "{\"error\": {\"message\": \"overloaded\"}}")).always(goodAnswer());

        assertThat(live("--mode=record-missing", "--only=D01")).isEqualTo(PipelineLauncher.EXIT_OK);

        assertThat(files("fixtures/D01/extract")).containsExactly("attempt-0001.json", "attempt-0002.json", "selected.json");
        assertThat(time.sleeps).containsExactly(Duration.ofSeconds(2));
    }

    // --- failures ---

    @Test
    void aFailedRefreshKeepsEveryPreviousOutputAndSelection() throws Exception {
        gemini.always(goodAnswer());
        live("--mode=record-missing");
        byte[] before = Files.readAllBytes(root.resolve("out/D01.json"));
        byte[] selectedBefore = Files.readAllBytes(root.resolve("fixtures/D01/extract/selected.json"));
        gemini.always(Reply.of(503, "{\"error\": {\"message\": \"overloaded\"}}"));

        assertThat(live("--mode=refresh")).isEqualTo(PipelineLauncher.EXIT_FAILED);

        assertThat(Files.readAllBytes(root.resolve("out/D01.json"))).isEqualTo(before);
        assertThat(Files.readAllBytes(root.resolve("fixtures/D01/extract/selected.json"))).isEqualTo(selectedBefore);
        assertThat(json("out-meta/D01.json").path("status").asText()).isEqualTo("failed");
        assertThat(json("out-meta/D01.json").path("output_written").asBoolean()).isFalse();
        assertThat(outputs()).containsExactly("D01.json", "D02.json", "D03.json"); // no temporary files left
    }

    @Test
    void aMissingKeyWhenACallIsNeededIsASetupErrorThatStopsTheRun() {
        int code = pipeline(NoKey.class, "--mode=record-missing");

        assertThat(code).isEqualTo(PipelineLauncher.EXIT_USAGE);
        assertThat(stderr()).contains("setup error: cannot call the model: GEMINI_API_KEY is not set")
                .contains("D02  NOT_PROCESSED");
        assertThat(root.resolve("out")).doesNotExist();
    }

    @Test
    void aSecondRunIsRefusedWhileTheLockIsHeld() throws Exception {
        Files.createDirectories(root.resolve(".run"));
        try (FileChannel channel = FileChannel.open(root.resolve(".run/pipeline.lock"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE); FileLock held = channel.lock()) {
            assertThat(pipeline(NoProviderAllowed.class)).isEqualTo(PipelineLauncher.EXIT_USAGE);
        }
        assertThat(stderr()).contains("another pipeline run holds");
        assertThat(root.resolve("out-meta")).doesNotExist();

        assertThat(pipeline(NoProviderAllowed.class)).isEqualTo(PipelineLauncher.EXIT_FAILED); // free again: runs
    }

    @Test
    void aMissingCatalogIsASetupError() {
        assertThat(pipeline(NoProviderAllowed.class, "--catalog=" + root.resolve("nope.json"))).isEqualTo(PipelineLauncher.EXIT_USAGE);
        assertThat(stderr()).contains("setup error: catalog:");
    }

    @Test
    void usageErrorsAndHelp() {
        assertThat(pipeline(NoProviderAllowed.class, "--frobnicate")).isEqualTo(PipelineLauncher.EXIT_USAGE);
        assertThat(stderr()).contains("unknown option '--frobnicate'").contains("Usage: pipeline");
        assertThat(pipeline(NoProviderAllowed.class, "--mode=fast")).isEqualTo(PipelineLauncher.EXIT_USAGE);
        assertThat(pipeline(NoProviderAllowed.class, "--help")).isEqualTo(PipelineLauncher.EXIT_OK);
        assertThat(stdout()).contains("--mode=record-missing");
    }

    // --- catalog drift through the pipeline ---

    @Test
    void replayWithAnotherCatalogRunsFromTheSameRecordings() throws Exception {
        gemini.always(goodAnswer());
        live("--mode=record-missing");
        JsonNode catalog = ExtractionFixtures.JSON.readTree(root.resolve("catalog/field_catalog.json").toFile());
        ((com.fasterxml.jackson.databind.node.ObjectNode) catalog).put("catalog_version", "changed");
        Path changed = root.resolve("changed-catalog.json");
        Files.write(changed, ExtractionFixtures.JSON.writeValueAsBytes(catalog));

        assertThat(pipeline(NoProviderAllowed.class, "--catalog=" + changed)).isEqualTo(PipelineLauncher.EXIT_OK);

        assertThat(json("out/D01.json").path("catalog_version").asText()).isEqualTo("changed");
        assertThat(json("out-meta/D01.json").path("notes").get(0).asText()).startsWith("the catalog changed since recording");
    }

    // --- lifecycle ---

    @Test
    void thePipelineContextIsClosedWhenTheRunEnds() {
        gemini.always(goodAnswer());
        live("--mode=record-missing", "--only=D01");
        assertThat(contextClosed).isTrue();
    }

    // --- helpers ---

    private JsonNode json(String path) {
        try {
            return ExtractionFixtures.JSON.readTree(root.resolve(path).toFile());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** The extraction outputs in out/, without duplicates.json. */
    private List<String> outputs() throws IOException {
        return files("out").stream().filter(f -> !f.equals("duplicates.json")).toList();
    }

    private List<String> files(String dir) throws IOException {
        try (Stream<Path> s = Files.list(root.resolve(dir))) {
            return s.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }
}
