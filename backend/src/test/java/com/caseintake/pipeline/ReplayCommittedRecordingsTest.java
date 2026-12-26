package com.caseintake.pipeline;

import com.caseintake.catalog.CatalogLoader;
import com.caseintake.catalog.FieldCatalog;
import com.caseintake.extraction.ExtractionFixtures;
import com.caseintake.output.OutputSchemaValidator;
import com.caseintake.output.OutputValidator;
import com.caseintake.provenance.DocumentText;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What {@code replay.sh} does, over the real committed recordings: the pipeline in strict replay, offline, on a
 * temporary copy of {@code documents/}, {@code catalog/} and {@code fixtures/}. With the committed catalog it must
 * rebuild the committed {@code out/}; with a changed catalog it must apply the change to the recorded values without
 * guessing: a value the new catalog rejects, and a field the recordings do not cover, become {@code unknown} with a
 * note, a removed field disappears, and everything else stays exactly as committed.
 */
class ReplayCommittedRecordingsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Path REPO = ExtractionFixtures.REPO;
    private static final List<String> CORE = List.of("D01", "D02", "D03", "D04", "D05", "D06", "D07", "D08");
    private static final String NOT_RECORDED =
            "The recorded response does not contain this field. It may have been added to the catalog after the response was recorded.";

    /** Fails the run if anything tries to create a live provider, which would need a key and the network. */
    @Configuration(proxyBeanMethods = false)
    static class NoProviderAllowed {
        @Bean
        @Primary
        LiveProviderSource forbidden() {
            return () -> {
                throw new AssertionError("strict replay must not create a live provider");
            };
        }
    }

    @TempDir
    Path root;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @BeforeEach
    void copyTheRepository() throws IOException {
        for (String dir : List.of("documents", "catalog", "fixtures")) {
            copyTree(REPO.resolve(dir), root.resolve(dir));
        }
    }

    // --- the committed catalog ---

    @Test
    void replayRebuildsTheCommittedOutputsOffline() throws IOException {
        assertThat(replay()).isEqualTo(PipelineLauncher.EXIT_OK);

        assertThat(stdout()).contains("pipeline (replay): 12 ok, 0 failed, 1 unsupported");
        // The same files as committed, duplicates.json included, so replay.sh reproduces out/ exactly.
        try (var replayed = Files.list(root.resolve("out")); var committed = Files.list(REPO.resolve("out"))) {
            assertThat(replayed.map(p -> p.getFileName().toString()).sorted().toList())
                    .isEqualTo(committed.map(p -> p.getFileName().toString()).sorted().toList());
        }
        assertThat(json(root.resolve("out/duplicates.json"))).isEqualTo(json(REPO.resolve("out/duplicates.json")));
        for (String id : CORE) {
            assertThat(json(root.resolve("out/" + id + ".json"))).as(id).isEqualTo(committed(id));
            JsonNode meta = json(root.resolve("out-meta/" + id + ".json"));
            assertThat(meta.path("status").asText()).as(id).isEqualTo("ok");
            assertThat(meta.path("source").asText()).as(id).isEqualTo("replayed");
            assertThat(meta.path("notes")).as(id).isEmpty();
        }
    }

    // --- a changed catalog ---

    /** The committed catalog with five changes, one of each kind a reviewer might make. */
    private static ObjectNode changedCatalog() throws IOException {
        ObjectNode catalog = (ObjectNode) JSON.readTree(REPO.resolve("catalog/field_catalog.json").toFile());
        catalog.put("catalog_version", "replay-test");
        ArrayNode fields = (ArrayNode) catalog.get("fields");
        for (Iterator<JsonNode> it = fields.iterator(); it.hasNext(); ) {
            ObjectNode field = (ObjectNode) it.next();
            switch (field.path("id").asText()) {
                // Removed.
                case "country" -> it.remove();
                // An option withdrawn.
                case "patient_sex" -> ((ArrayNode) field.get("options")).removeIf(o -> o.path("code").asText().equals("female"));
                // A tighter pattern.
                case "patient_initials" -> ((ObjectNode) field.get("validation")).put("pattern", "^[A-Z]{2}$");
                // Another type.
                case "suspect_drug_dose_value" -> {
                    field.put("type", "string");
                    field.remove("validation");
                }
                default -> { }
            }
        }
        // Added.
        fields.addObject().put("id", "patient_weight_kg").put("label", "Weight (kg)").put("section", "patient")
                .put("type", "number").put("guidance", "Body weight in kilograms.");
        return catalog;
    }

    @Test
    void aChangedCatalogIsAppliedToTheRecordedValuesWithoutGuessing() throws IOException {
        byte[] committedCatalog = Files.readAllBytes(root.resolve("catalog/field_catalog.json"));
        Path changedFile = root.resolve("changed-catalog.json");
        Files.write(changedFile, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(changedCatalog()));
        FieldCatalog changed = CatalogLoader.parse(Files.readAllBytes(changedFile), "changed-catalog.json");

        assertThat(replay("--catalog=" + changedFile)).isEqualTo(PipelineLauncher.EXIT_OK);

        // Rules for the changed fields: when the committed value breaks the new rule, the field must become unknown.
        Map<String, Predicate<JsonNode>> broken = Map.of(
                "patient_sex", v -> v.asText().equals("female"),
                "patient_initials", v -> !v.asText().matches("^[A-Z]{2}$"),
                "suspect_drug_dose_value", JsonNode::isNumber);
        Map<String, Integer> invalidated = new HashMap<>();
        Map<String, Integer> kept = new HashMap<>();
        int casesSeen = 0;

        for (String id : CORE) {
            JsonNode before = committed(id);
            JsonNode after = json(root.resolve("out/" + id + ".json"));
            DocumentText text = ExtractionFixtures.document(id);

            assertThat(OutputSchemaValidator.validate(after)).as(id + " schema").isEmpty();
            assertThat(OutputValidator.validate(after, changed, text)).as(id + " contract").isEmpty();
            assertThat(after.path("catalog_version").asText()).isEqualTo("replay-test");
            assertThat(after.path("flags")).as(id).isEqualTo(before.path("flags"));
            assertThat(after.path("cases")).as(id).hasSameSizeAs(before.path("cases"));
            assertThat(json(root.resolve("out-meta/" + id + ".json")).path("notes").toString())
                    .as(id).contains("the catalog changed since recording (1.0 -> replay-test)");

            for (int c = 0; c < after.path("cases").size(); c++) {
                casesSeen++;
                JsonNode was = before.path("cases").get(c).path("fields");
                JsonNode now = after.path("cases").get(c).path("fields");
                String where = id + " case " + c + " ";

                assertThat(now.has("country")).as(where + "removed field").isFalse();
                assertThat(now.path("patient_weight_kg")).as(where + "added field")
                        .isEqualTo(JSON.createObjectNode().put("status", "unknown").put("note", NOT_RECORDED));

                for (Iterator<String> names = now.fieldNames(); names.hasNext(); ) {
                    String field = names.next();
                    if (field.equals("patient_weight_kg")) continue;
                    JsonNode old = was.path(field);
                    boolean breaks = broken.containsKey(field) && old.path("status").asText().equals("extracted")
                            && broken.get(field).test(old.path("value"));
                    if (breaks) {
                        invalidated.merge(field, 1, Integer::sum);
                        assertThat(now.path(field).path("status").asText()).as(where + field).isEqualTo("unknown");
                        assertThat(now.path(field).has("value")).as(where + field).isFalse();
                        assertThat(now.path(field).path("note").asText()).as(where + field)
                                .startsWith("Not verified: the model's value").contains("fails the catalog");
                    } else {
                        if (broken.containsKey(field)) kept.merge(field, 1, Integer::sum);
                        // Unchanged: same status, value, confidence, evidence and note as committed.
                        assertThat(now.path(field)).as(where + field).isEqualTo(old);
                    }
                }
            }
        }
        assertThat(casesSeen).isEqualTo(8);
        // The test means something only if each change actually met a recorded value, both ways where possible.
        assertThat(invalidated).containsKeys("patient_sex", "patient_initials", "suspect_drug_dose_value");
        assertThat(kept).containsKeys("patient_sex", "patient_initials");
        // The committed catalog is untouched; the changed one was a separate file.
        assertThat(Files.readAllBytes(root.resolve("catalog/field_catalog.json"))).isEqualTo(committedCatalog);
    }

    // --- failures are clear, never a silent live call ---

    @Test
    void aMissingRecordingFailsTheRunAndNamesTheDocument() throws IOException {
        Files.delete(root.resolve("fixtures/D03/extract/selected.json"));

        assertThat(replay()).isEqualTo(PipelineLauncher.EXIT_FAILED);

        assertThat(stderr()).contains("pipeline (replay): 11 ok, 1 failed, 1 unsupported").contains("no recording is selected for D03/extract");
        assertThat(root.resolve("out/D03.json")).doesNotExist();
        assertThat(json(root.resolve("out-meta/D03.json")).path("status").asText()).isEqualTo("failed");
        assertThat(json(root.resolve("out/D01.json"))).isEqualTo(committed("D01"));
    }

    @Test
    void aChangedRecordingFailsTheRun() throws IOException {
        Path attempt = root.resolve("fixtures/D05/extract/attempt-0022.json");
        // Any change to the bytes, even one that keeps the JSON the same, breaks the recorded SHA-256.
        Files.writeString(attempt, Files.readString(attempt) + "\n");

        assertThat(replay("--only=D05")).isEqualTo(PipelineLauncher.EXIT_FAILED);

        assertThat(stderr()).contains("changed after it was selected");
    }

    // --- helpers ---

    private int replay(String... args) {
        // As replay.sh runs it: the committed out/ includes the stretch documents.
        List<String> all = new ArrayList<>(List.of("--root=" + root, "--mode=replay", "--include-stretch"));
        all.addAll(List.of(args));
        return PipelineLauncher.launch(all.toArray(String[]::new), new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), NoProviderAllowed.class);
    }

    private String stdout() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String stderr() {
        return err.toString(StandardCharsets.UTF_8);
    }

    private static JsonNode committed(String id) throws IOException {
        return json(REPO.resolve("out/" + id + ".json"));
    }

    private static JsonNode json(Path file) throws IOException {
        return JSON.readTree(file.toFile());
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path p : (Iterable<Path>) paths::iterator) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(p, target);
                }
            }
        }
    }
}
