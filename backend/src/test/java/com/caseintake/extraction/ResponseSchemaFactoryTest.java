package com.caseintake.extraction;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.catalog.FieldDefinition;
import com.caseintake.catalog.FieldOption;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static com.caseintake.extraction.ExtractionFixtures.CATALOG;
import static org.assertj.core.api.Assertions.assertThat;

class ResponseSchemaFactoryTest {

    private final ObjectNode schema = ResponseSchemaFactory.create(CATALOG);
    private final JsonNode candidate = schema.at("/properties/candidates/items");

    @Test
    void everyObjectIsClosedAndRequiresAllItsProperties() {
        assertClosedAndComplete(schema);
    }

    @Test
    void requiresTheFourCriteria() {
        JsonNode criteria = candidate.at("/properties/minimum_criteria");
        assertThat(names(criteria.get("required"))).containsExactly("identifiable_patient", "reporter", "suspect_drug", "adverse_event");
        assertThat(names(criteria.at("/properties/reporter/properties/status/enum"))).containsExactly("present", "absent", "unclear");
        assertThat(names(candidate.get("required"))).containsExactly("label", "identity_quote", "minimum_criteria", "fields");
    }

    @Test
    void hasOneFieldPerCatalogFieldWithTheCatalogsStatusesAndConfidences() {
        JsonNode fields = candidate.at("/properties/fields");
        assertThat(names(fields.get("required"))).containsExactlyElementsOf(CATALOG.fields().stream().map(FieldDefinition::id).toList());
        for (FieldDefinition f : CATALOG.fields()) {
            JsonNode field = fields.at("/properties/" + f.id());
            assertThat(names(field.at("/properties/status/enum"))).containsExactlyElementsOf(CATALOG.statuses().keySet());
            assertThat(names(field.at("/properties/confidence/anyOf/0/enum"))).containsExactlyElementsOf(CATALOG.confidenceLevels());
            assertThat(field.at("/properties/value/anyOf/1/type").asText()).isEqualTo("null");
            assertThat(field.get("description").asText()).contains(f.label());
        }
    }

    @Test
    void valueSchemasFollowTheCatalogType() {
        for (FieldDefinition f : CATALOG.fields()) {
            JsonNode v = ResponseSchemaFactory.valueSchema(f);
            List<String> codes = f.options().stream().map(FieldOption::code).toList();
            switch (f.type()) {
                case STRING -> assertThat(v.get("type").asText()).isEqualTo("string");
                case INTEGER, NUMBER -> {
                    assertThat(v.get("type").asText()).isEqualTo(f.type().jsonName());
                    if (f.validation().min() != null) assertThat(v.get("minimum").decimalValue()).isEqualByComparingTo(f.validation().min().value());
                    if (f.validation().max() != null) assertThat(v.get("maximum").decimalValue()).isEqualByComparingTo(f.validation().max().value());
                }
                case DATE -> assertThat(v.get("format").asText()).isEqualTo("date");
                case CODED -> assertThat(names(v.get("enum"))).containsExactlyElementsOf(codes);
                case CODED_MULTI -> assertThat(names(v.at("/items/enum"))).containsExactlyElementsOf(codes);
                case STRING_LIST -> assertThat(v.at("/items/type").asText()).isEqualTo("string");
            }
        }
    }

    @Test
    void theRecordedGeminiAnswerConformsToTheGeneratedSchema() {
        JsonSchema validator = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7).getSchema(schema);
        assertThat(validator.validate(ExtractionFixtures.recordedD01Answer())).isEmpty();
    }

    @Test
    void followsACatalogChange() {
        ObjectNode json = ExtractionFixtures.catalogJson();
        ArrayNode fields = (ArrayNode) json.get("fields");
        fields.addObject().put("id", "patient_weight_kg").put("label", "Weight (kg)")
                .put("section", json.get("sections").get(0).get("id").asText()).put("type", "number")
                .putObject("validation").put("min", 0.5).put("max", 400);
        FieldCatalog changed = ExtractionFixtures.catalog(json);

        JsonNode f = ResponseSchemaFactory.create(changed).at("/properties/candidates/items/properties/fields");
        assertThat(names(f.get("required"))).endsWith("patient_weight_kg");
        assertThat(f.at("/properties/patient_weight_kg/properties/value/anyOf/0/minimum").decimalValue()).isEqualByComparingTo("0.5");
        assertThat(f.at("/properties/patient_weight_kg/properties/value/anyOf/0/maximum").asInt()).isEqualTo(400);
    }

    private static void assertClosedAndComplete(JsonNode node) {
        if (node.isObject()) {
            if ("object".equals(node.path("type").asText()) && node.has("properties")) {
                assertThat(node.get("additionalProperties").asBoolean(true)).as(node.toString()).isFalse();
                assertThat(names(node.get("required"))).containsExactlyInAnyOrderElementsOf(names(node.get("properties")));
            }
            node.elements().forEachRemaining(ResponseSchemaFactoryTest::assertClosedAndComplete);
        } else if (node.isArray()) {
            node.elements().forEachRemaining(ResponseSchemaFactoryTest::assertClosedAndComplete);
        }
    }

    private static List<String> names(JsonNode node) {
        List<String> list = new ArrayList<>();
        if (node.isArray()) node.forEach(n -> list.add(n.asText()));
        else node.fieldNames().forEachRemaining(list::add);
        return list;
    }
}
