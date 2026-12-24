package com.caseintake.output;

import com.caseintake.catalog.FieldDefinition;
import com.caseintake.catalog.FieldType;
import com.caseintake.provenance.TextSpan;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.caseintake.output.OutputFixtures.CATALOG;
import static com.caseintake.output.OutputFixtures.EXAMPLE;
import static com.caseintake.output.OutputFixtures.tree;
import static org.assertj.core.api.Assertions.assertThat;

class OutputJsonTest {

    @Test
    void bindsTheSuppliedExampleToTheModel() {
        ExtractionOutput output = OutputJson.bind(EXAMPLE).orElseThrow();

        assertThat(output.documentId()).isEqualTo(EXAMPLE.get("document_id").asText());
        assertThat(output.catalogVersion()).isEqualTo(CATALOG.version());
        assertThat(output.model()).isEqualTo(EXAMPLE.get("model").asText());
        assertThat(output.flags()).isEmpty();
        assertThat(output.cases()).hasSize(1);

        OutputCase c = output.cases().get(0);
        assertThat(c.caseIndex()).isZero();
        assertThat(c.label()).isEqualTo(EXAMPLE.get("cases").get(0).get("label").asText());
        assertThat(c.fields()).hasSize(CATALOG.fields().size());

        // One field of each JSON shape, picked by catalog type.
        for (FieldDefinition f : CATALOG.fields()) {
            FieldResult r = c.fields().get(f.id());
            JsonNode json = EXAMPLE.get("cases").get(0).get("fields").get(f.id());
            assertThat(r.status().jsonName()).isEqualTo(json.get("status").asText());
            assertThat(r.value()).isEqualTo(json.get("value"));
            assertThat(r.confidence().jsonName()).isEqualTo(json.get("confidence").asText());
            assertThat(r.provenance()).hasSize(json.get("provenance").size());
            Provenance p = r.provenance().get(0);
            assertThat(p.quote()).isEqualTo(json.get("provenance").get(0).get("quote").asText());
            assertThat(p.start()).isEqualTo(json.get("provenance").get(0).get("start").asInt());
            assertThat(p.page()).isNull();
            if (f.type() == FieldType.STRING_LIST || f.type() == FieldType.CODED_MULTI) {
                assertThat(r.value().isArray()).isTrue();
            }
        }
    }

    @Test
    void writingTheBoundExampleGivesTheSameJson() {
        ExtractionOutput output = OutputJson.bind(EXAMPLE).orElseThrow();
        assertThat(tree(OutputJson.write(output))).isEqualTo(EXAMPLE);
    }

    @Test
    void writesLfIndentedJsonInSchemaOrderWithAFinalNewline() {
        String json = new String(OutputJson.write(OutputJson.bind(EXAMPLE).orElseThrow()), StandardCharsets.UTF_8);
        assertThat(json).doesNotContain("\r").endsWith("}\n");
        assertThat(json).startsWith("{\n  \"document_id\": \"D01\",\n  \"catalog_version\": \"1.0\",\n");
        assertThat(json).contains("\"flags\": [],");
        assertThat(json.indexOf("\"status\"")).isLessThan(json.indexOf("\"value\""));
        assertThat(json.indexOf("\"value\"")).isLessThan(json.indexOf("\"confidence\""));
        assertThat(json.indexOf("\"confidence\"")).isLessThan(json.indexOf("\"provenance\""));
    }

    @Test
    void omitsAbsentPropertiesInsteadOfWritingNull() {
        Map<String, FieldResult> fields = new LinkedHashMap<>();
        fields.put("some_field", FieldResult.unknown(null));
        ExtractionOutput output = new ExtractionOutput("D99", "1.0", null, null, List.of(new OutputCase(0, null, fields)));

        String json = new String(OutputJson.write(output), StandardCharsets.UTF_8);
        assertThat(json).doesNotContain("null").doesNotContain("\"model\"").doesNotContain("\"label\"");
        JsonNode field = tree(OutputJson.write(output)).get("cases").get(0).get("fields").get("some_field");
        assertThat(field.size()).isEqualTo(1);
        assertThat(field.get("status").asText()).isEqualTo("unknown");
    }

    @Test
    void keepsAnEmptyListValueForExtractedFields() {
        FieldResult r = FieldResult.extracted(JsonNodeFactory.instance.arrayNode(), Confidence.HIGH,
                List.of(new Provenance("none at all", 0, 11, null)), null);
        ExtractionOutput output = new ExtractionOutput("D99", "1.0", null, List.of(),
                List.of(new OutputCase(0, null, Map.of("list_field", r))));
        assertThat(tree(OutputJson.write(output)).at("/cases/0/fields/list_field/value").isArray()).isTrue();
    }

    @Test
    void jsonToJavaExample() {
        String json = """
                {"document_id": "D01", "catalog_version": "1.0", "cases": [{"case_index": 0, "fields": {
                  "patient_age_years": {"status": "extracted", "value": 54, "confidence": "high",
                                        "provenance": [{"quote": "54-year-old", "start": 288, "end": 299}]},
                  "patient_initials":  {"status": "unknown", "note": "Initials withheld"}}}]}""";
        ExtractionOutput output = OutputJson.bind(tree(json.getBytes(StandardCharsets.UTF_8))).orElseThrow();

        FieldResult age = output.cases().get(0).fields().get("patient_age_years");
        assertThat(age).isEqualTo(FieldResult.extracted(IntNode.valueOf(54), Confidence.HIGH,
                List.of(new Provenance("54-year-old", 288, 299, null)), null));
        assertThat(output.cases().get(0).fields().get("patient_initials")).isEqualTo(FieldResult.unknown("Initials withheld"));
        assertThat(output.flags()).isEmpty();
        assertThat(output.model()).isNull();
    }

    @Test
    void provenanceFromALocatedSpan() {
        assertThat(Provenance.of(new TextSpan(288, 299, "54-year-old"))).isEqualTo(new Provenance("54-year-old", 288, 299, null));
        FieldResult r = FieldResult.extractedFromSpans(IntNode.valueOf(54), Confidence.HIGH,
                List.of(new TextSpan(288, 299, "54-year-old")), null);
        assertThat(r.provenance()).containsExactly(new Provenance("54-year-old", 288, 299, null));
    }

    @Test
    void factoriesProduceOnlyAllowedShapes() {
        assertThat(FieldResult.unknown("n")).extracting(FieldResult::value, FieldResult::confidence, FieldResult::provenance)
                .containsOnlyNulls();
        FieldResult conflict = FieldResult.conflict("54 or 45", List.of());
        assertThat(conflict.status()).isEqualTo(FieldStatus.CONFLICT);
        assertThat(conflict.value()).isNull();
        assertThat(conflict.provenance()).isNull();
    }
}
