package com.caseintake.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.caseintake.catalog.ValueValidatorTest.json;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The follow-up session will add a field to the catalog and expect the system to pick it up with no code change.
 * These tests do that to a copy of the supplied catalog: no production code knows the new fields.
 */
class CatalogExtensionTest {

    @Test
    void newFieldsOfExistingTypesLoadAndValidate(@TempDir Path dir) throws IOException {
        ObjectNode catalog = TestFiles.suppliedCatalogJson();
        ArrayNode fields = (ArrayNode) catalog.get("fields");
        int originalCount = fields.size();
        String section = catalog.get("sections").get(1).get("id").asText();

        fields.addObject()
                .put("id", "batch_number").put("label", "Batch number").put("section", section).put("type", "string")
                .put("guidance", "Manufacturer batch or lot number, as printed.")
                .putObject("validation").put("pattern", "^[A-Z0-9-]{4,20}$");
        fields.addObject()
                .put("id", "patient_weight_kg").put("label", "Weight (kg)").put("section", section).put("type", "number")
                .putObject("validation").put("min", 0.5).put("max", 400);
        ObjectNode action = fields.addObject()
                .put("id", "action_taken").put("label", "Action taken").put("section", section).put("type", "coded_multi");
        action.putArray("options")
                .add(option("withdrawn", "Drug withdrawn"))
                .add(option("dose_reduced", "Dose reduced"))
                .add(option("none", "No action"));

        Path file = dir.resolve("field_catalog.json");
        Files.write(file, TestFiles.bytes(catalog));
        FieldCatalog loaded = CatalogLoader.load(file);

        assertThat(loaded.fields()).hasSize(originalCount + 3);
        assertThat(loaded.fields().subList(originalCount, originalCount + 3))
                .extracting(FieldDefinition::id).containsExactly("batch_number", "patient_weight_kg", "action_taken");
        assertThat(loaded.field("batch_number").orElseThrow().guidance()).startsWith("Manufacturer batch");

        assertThat(ValueValidator.validate(loaded, "batch_number", json("\"AB-1234\""))).isEmpty();
        assertThat(ValueValidator.validate(loaded, "batch_number", json("\"ab\""))).isPresent();
        assertThat(ValueValidator.validate(loaded, "patient_weight_kg", json("72.5"))).isEmpty();
        assertThat(ValueValidator.validate(loaded, "patient_weight_kg", json("0.25"))).contains("below min 0.5");
        assertThat(ValueValidator.validate(loaded, "action_taken", json("[\"withdrawn\",\"dose_reduced\"]"))).isEmpty();
        assertThat(ValueValidator.validate(loaded, "action_taken", json("[\"none\",\"withdrawn\"]")))
                .contains("'none' must stand alone");

        // The original fields are untouched.
        FieldCatalog supplied = CatalogLoader.load(TestFiles.suppliedCatalog());
        assertThat(loaded.fields().subList(0, originalCount)).isEqualTo(supplied.fields());
    }

    @Test
    void changedRulesTakeEffectWithoutCodeChanges(@TempDir Path dir) throws IOException {
        ObjectNode catalog = TestFiles.suppliedCatalogJson();
        ObjectNode integerField = null;
        for (JsonNode f : catalog.get("fields")) {
            if (f.get("type").asText().equals("integer")) integerField = (ObjectNode) f;
        }
        assertThat(integerField).as("the supplied catalog has an integer field").isNotNull();
        String id = integerField.get("id").asText();
        FieldCatalog before = CatalogLoader.load(TestFiles.suppliedCatalog());
        long oldMax = integerField.get("validation").get("max").asLong();

        ((ObjectNode) integerField.get("validation")).put("max", oldMax + 30);
        Path file = dir.resolve("field_catalog.json");
        Files.write(file, TestFiles.bytes(catalog));
        FieldCatalog after = CatalogLoader.load(file);

        JsonNode aboveOldMax = json(Long.toString(oldMax + 10));
        assertThat(ValueValidator.validate(before, id, aboveOldMax)).contains("above max " + oldMax);
        assertThat(ValueValidator.validate(after, id, aboveOldMax)).isEmpty();
    }

    private static ObjectNode option(String code, String label) {
        return TestFiles.JSON.createObjectNode().put("code", code).put("label", label);
    }
}
