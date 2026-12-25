package com.caseintake.api;

import com.caseintake.CaseIntakeApplication;
import com.caseintake.llm.LlmProvider;
import com.caseintake.llm.ModelCallExecutor;
import com.caseintake.llm.config.LlmProviderFactory;
import com.caseintake.pipeline.PipelineService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.caseintake.api.CommittedData.CORE;
import static com.caseintake.api.CommittedData.LISTED;
import static com.caseintake.api.CommittedData.JSON;
import static com.caseintake.api.CommittedData.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** The API over HTTP, in the real {@code serve} configuration, over a copy of the committed data. */
@SpringBootTest(classes = CaseIntakeApplication.class)
@AutoConfigureMockMvc
class ReviewApiTest {

    private static final Path ROOT = copyOfCommittedData();

    @Autowired
    MockMvc mvc;

    @Autowired
    ApplicationContext context;

    @DynamicPropertySource
    static void data(DynamicPropertyRegistry registry) {
        registry.add("app.data.root", ROOT::toString);
    }

    @AfterAll
    static void removeCopy() throws IOException {
        FileSystemUtils.deleteRecursively(ROOT);
    }

    @Test
    void healthReportsTheCatalogVersionAndTheNumberOfDocuments() throws Exception {
        JsonNode health = getJson("/api/health", 200);
        assertThat(health.get("status").asText()).isEqualTo("ok");
        assertThat(health.get("catalog_version").asText()).isEqualTo("1.0");
        assertThat(health.get("documents").asInt()).isEqualTo(LISTED.size());
    }

    @Test
    void theCatalogIsTheCatalogFile() throws Exception {
        assertThat(getJson("/api/catalog", 200)).isEqualTo(json(ROOT.resolve("catalog/field_catalog.json")));
    }

    @Test
    void theListHasEveryDocumentWithItsTitleCasesFlagsAndStates() throws Exception {
        JsonNode list = getJson("/api/documents", 200);
        assertThat(list).hasSize(LISTED.size());
        JsonNode d04 = list.get(CORE.indexOf("D04"));
        assertThat(fieldNames(d04)).containsExactly("id", "title", "stretch", "text_available", "source_file",
                "case_count", "flags", "output_status", "run_status", "recording_usable", "drift");
        assertThat(d04.get("id").asText()).isEqualTo("D04");
        assertThat(d04.get("case_count").asInt()).isEqualTo(2);
        assertThat(d04.get("output_status").asText()).isEqualTo("valid");
        assertThat(d04.get("run_status").asText()).isEqualTo("ok");
        assertThat(list.get(CORE.indexOf("D06")).get("case_count").asInt()).isZero();
    }

    @Test
    void theDetailHasTheTextTheOutputAsCommittedAndItsStates() throws Exception {
        JsonNode d05 = getJson("/api/documents/D05", 200);
        assertThat(fieldNames(d05)).containsExactly("id", "title", "stretch", "text_available", "source_file", "text",
                "output", "output_status", "output_problems", "run", "recording");
        assertThat(d05.get("text").asText()).isEqualTo(Files.readString(ROOT.resolve("documents/D05.txt")));
        assertThat(d05.get("output")).isEqualTo(json(ROOT.resolve("out/D05.json")));
        assertThat(d05.get("output_status").asText()).isEqualTo("valid");
        assertThat(d05.get("run").get("status").asText()).isEqualTo("ok");
        assertThat(d05.get("run").get("output_written").asBoolean()).isTrue();
        assertThat(d05.get("recording").get("fixture").asText()).isEqualTo("D05/extract/attempt-0002.json");
        assertThat(d05.get("recording").get("usable").asBoolean()).isTrue();
        assertThat(d05.get("recording").get("drift")).isEmpty();
    }

    @Test
    void anUnknownDocumentIsA404WithAnErrorBody() throws Exception {
        JsonNode error = getJson("/api/documents/D99", 404);
        assertThat(error.get("error").asText()).isEqualTo("not_found");
        assertThat(error.get("message").asText()).isEqualTo("no document 'D99'");
        assertThat(mvc.perform(get("/api/documents/..%2Fcatalog")).andReturn().getResponse().getStatus())
                .isIn(400, 404);
    }

    @Test
    void theApiIsReadOnly() throws Exception {
        Map<String, String> before = CommittedData.snapshot(ROOT);
        for (MockHttpServletRequestBuilder write : List.of(post("/api/documents/D01"), put("/api/documents/D01"),
                patch("/api/documents/D01"), delete("/api/documents/D01"), post("/api/documents"),
                post("/api/catalog"), put("/api/catalog"))) {
            int status = mvc.perform(write.contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andReturn().getResponse().getStatus();
            assertThat(status).as(write.toString()).isEqualTo(405);
        }
        getJson("/api/health", 200);
        getJson("/api/catalog", 200);
        getJson("/api/documents", 200);
        for (String id : CORE) {
            getJson("/api/documents/" + id, 200);
        }
        assertThat(CommittedData.snapshot(ROOT)).isEqualTo(before);
    }

    @Test
    void theServeContextHasNoModelProviderOrPipeline() {
        assertThat(context.getBeanNamesForType(LlmProvider.class)).isEmpty();
        assertThat(context.getBeanNamesForType(ModelCallExecutor.class)).isEmpty();
        assertThat(context.getBeanNamesForType(LlmProviderFactory.class)).isEmpty();
        assertThat(context.getBeanNamesForType(PipelineService.class)).isEmpty();
    }

    @Test
    void responsesCarryNoRecordedExchangeNoCredentialAndNoLocalPath() throws Exception {
        StringBuilder all = new StringBuilder();
        for (String path : List.of("/api/health", "/api/catalog", "/api/documents", "/api/documents/D99")) {
            all.append(body(path));
        }
        for (String id : CORE) {
            all.append(body("/api/documents/" + id));
        }
        assertThat(all.toString()).doesNotContain("x-goog-api-key", "REDACTED", "api-revision", "generativelanguage",
                ROOT.toString(), ROOT.toString().replace('\\', '/'), System.getProperty("user.home"));
    }

    @Test
    void duplicatesAreServedReadOnly() throws Exception {
        JsonNode duplicates = getJson("/api/duplicates", 200);
        assertThat(duplicates.get("status").asText()).isEqualTo("valid");
        assertThat(duplicates.get("problems")).isEmpty();
        // Each committed group is served with its ids, confidence and reason as written, and its pair still holds.
        JsonNode committed = json(ROOT.resolve("out/duplicates.json")).get("groups");
        assertThat(duplicates.get("groups")).hasSize(committed.size());
        for (int i = 0; i < committed.size(); i++) {
            JsonNode served = duplicates.get("groups").get(i);
            for (String key : List.of("document_ids", "confidence", "reason")) {
                assertThat(served.get(key)).as(key).isEqualTo(committed.get(i).get(key));
            }
            assertThat(served.get("pairs")).allSatisfy(pair -> assertThat(pair.get("supported").asBoolean()).isTrue());
        }
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/duplicates"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isMethodNotAllowed());
    }

    private JsonNode getJson(String path, int status) throws Exception {
        var response = mvc.perform(get(path)).andReturn().getResponse();
        assertThat(response.getStatus()).as(path).isEqualTo(status);
        assertThat(response.getContentType()).as(path).startsWith(MediaType.APPLICATION_JSON_VALUE);
        return JSON.readTree(response.getContentAsByteArray());
    }

    private String body(String path) throws Exception {
        return mvc.perform(get(path)).andReturn().getResponse().getContentAsString();
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static Path copyOfCommittedData() {
        try {
            return CommittedData.copyTo(Files.createTempDirectory("case-intake-api-"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
