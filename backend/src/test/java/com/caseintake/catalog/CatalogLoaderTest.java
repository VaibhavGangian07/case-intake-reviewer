package com.caseintake.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CatalogLoaderTest {

    @Test
    void loadsTheSuppliedCatalogCompletelyAndInOrder() {
        FieldCatalog catalog = CatalogLoader.load(TestFiles.suppliedCatalog());
        JsonNode raw = TestFiles.suppliedCatalogJson();

        assertThat(catalog.version()).isEqualTo(raw.get("catalog_version").asText());
        assertThat(catalog.statuses()).containsOnlyKeys("extracted", "unknown", "conflict");
        assertThat(catalog.confidenceLevels()).containsExactly("high", "medium", "low");
        assertThat(catalog.sections()).hasSize(raw.get("sections").size());
        assertThat(catalog.fields()).hasSize(raw.get("fields").size()).hasSize(16);

        // Every field matches its JSON: id, type, option codes, guidance, in catalog order.
        for (int i = 0; i < catalog.fields().size(); i++) {
            FieldDefinition field = catalog.fields().get(i);
            JsonNode json = raw.get("fields").get(i);
            assertThat(field.id()).isEqualTo(json.get("id").asText());
            assertThat(field.label()).isEqualTo(json.get("label").asText());
            assertThat(field.section()).isEqualTo(json.get("section").asText());
            assertThat(field.type().jsonName()).isEqualTo(json.get("type").asText());
            assertThat(field.guidance()).isEqualTo(json.has("guidance") ? json.get("guidance").asText() : null);
            List<String> codes = new ArrayList<>();
            json.path("options").forEach(o -> codes.add(o.get("code").asText()));
            assertThat(field.options()).extracting(FieldOption::code).containsExactlyElementsOf(codes);
            assertThat(catalog.field(field.id())).containsSame(field);
        }
    }

    @Test
    void readsValidationRulesFromTheCatalog() {
        FieldCatalog catalog = CatalogLoader.load(TestFiles.suppliedCatalog());
        for (JsonNode json : TestFiles.suppliedCatalogJson().get("fields")) {
            FieldValidation v = catalog.field(json.get("id").asText()).orElseThrow().validation();
            JsonNode rules = json.path("validation");
            assertThat(v.pattern() == null ? null : v.pattern().source())
                    .isEqualTo(rules.has("pattern") ? rules.get("pattern").asText() : null);
            assertThat(v.min() == null ? null : v.min().text()).isEqualTo(rules.has("min") ? rules.get("min").asText() : null);
            assertThat(v.max() == null ? null : v.max().text()).isEqualTo(rules.has("max") ? rules.get("max").asText() : null);
        }
    }

    @Test
    void unknownFieldIdIsEmpty() {
        assertThat(CatalogLoader.load(TestFiles.suppliedCatalog()).field("no_such_field")).isEmpty();
    }

    // --- broken catalogs: each is a copy of the supplied one with one defect ---

    @Test
    void rejectsDuplicateFieldId() {
        assertRejected(c -> fields(c).add(fields(c).get(0).deepCopy()), "duplicate id");
    }

    @Test
    void rejectsUnknownType() {
        assertRejected(c -> stringField(c).put("type", "text"), "unknown type 'text'");
    }

    @Test
    void rejectsCodedFieldWithoutOptions() {
        assertRejected(c -> codedField(c).remove("options"), "needs a non-empty options array");
    }

    @Test
    void rejectsOptionsOnStringField() {
        assertRejected(c -> stringField(c).putArray("options").addObject().put("code", "x").put("label", "X"),
                "options are only allowed on coded and coded_multi fields");
    }

    @Test
    void rejectsDuplicateOptionCode() {
        assertRejected(c -> {
            ArrayNode options = (ArrayNode) codedField(c).get("options");
            options.add(options.get(0).deepCopy());
        }, "duplicate option code");
    }

    @Test
    void rejectsUndefinedSection() {
        assertRejected(c -> stringField(c).put("section", "nowhere"), "section 'nowhere' is not defined");
    }

    @Test
    void rejectsUnknownValidationKey() {
        assertRejected(c -> stringField(c).putObject("validation").put("maxLength", 4), "unknown validation key 'maxLength'");
    }

    @Test
    void rejectsPatternOnNonStringField() {
        assertRejected(c -> codedField(c).putObject("validation").put("pattern", "^a$"),
                "pattern is only allowed on string fields");
    }

    @Test
    void rejectsLimitsOnNonNumericField() {
        assertRejected(c -> stringField(c).putObject("validation").put("min", 1),
                "min is only allowed on integer and number fields");
    }

    @Test
    void rejectsNonNumericLimit() {
        assertRejected(c -> numericField(c).putObject("validation").put("max", "120"), "max must be a finite number");
    }

    @Test
    void rejectsMinAboveMax() {
        assertRejected(c -> numericField(c).putObject("validation").put("min", 10).put("max", 5),
                "min 10 is greater than max 5");
    }

    @Test
    void rejectsPythonOnlyPatternSyntaxInsteadOfMatchingDifferently() {
        assertRejected(c -> stringField(c).putObject("validation").put("pattern", "(?P<initials>[A-Z]+)"),
                "pattern cannot be compiled");
    }

    @Test
    void rejectsStatusesThatDifferFromTheOutputSchema() {
        assertRejected(c -> ((ObjectNode) c.get("statuses")).put("maybe", "Perhaps."), "statuses: must be exactly");
    }

    @Test
    void rejectsMissingFields() {
        assertRejected(c -> c.remove("fields"), "fields: a non-empty array is required");
    }

    @Test
    void reportsEveryProblemAtOnce() {
        ObjectNode catalog = TestFiles.suppliedCatalogJson();
        field(catalog, 0).put("type", "text");
        field(catalog, 1).put("section", "nowhere");
        assertThatThrownBy(() -> CatalogLoader.parse(TestFiles.bytes(catalog), "test"))
                .isInstanceOfSatisfying(CatalogException.class, e -> assertThat(e.problems()).hasSize(2));
    }

    @Test
    void rejectsInvalidJson() {
        assertThatThrownBy(() -> CatalogLoader.parse("{\"fields\": [".getBytes(StandardCharsets.UTF_8), "test"))
                .isInstanceOf(CatalogException.class).hasMessageContaining("not valid JSON");
    }

    @Test
    void rejectsRepeatedJsonKey() {
        String json = "{\"catalog_version\": \"1\", \"catalog_version\": \"2\"}";
        assertThatThrownBy(() -> CatalogLoader.parse(json.getBytes(StandardCharsets.UTF_8), "test"))
                .isInstanceOf(CatalogException.class).hasMessageContaining("Duplicate field 'catalog_version'");
    }

    @Test
    void rejectsMissingFile(@TempDir Path dir) {
        assertThatThrownBy(() -> CatalogLoader.load(dir.resolve("missing.json")))
                .isInstanceOf(CatalogException.class).hasMessageContaining("cannot read file");
    }

    private static void assertRejected(Consumer<ObjectNode> defect, String expectedProblem) {
        ObjectNode catalog = TestFiles.suppliedCatalogJson();
        defect.accept(catalog);
        assertThatThrownBy(() -> CatalogLoader.parse(TestFiles.bytes(catalog), "test"))
                .isInstanceOf(CatalogException.class)
                .hasMessageContaining(expectedProblem);
    }

    private static ArrayNode fields(ObjectNode catalog) {
        return (ArrayNode) catalog.get("fields");
    }

    private static ObjectNode field(ObjectNode catalog, int index) {
        return (ObjectNode) fields(catalog).get(index);
    }

    /** The first field of a given type, found by type so the tests never name a field id. */
    private static ObjectNode firstOfType(ObjectNode catalog, String type) {
        for (JsonNode f : fields(catalog)) {
            if (f.get("type").asText().equals(type)) return (ObjectNode) f;
        }
        throw new IllegalStateException("no " + type + " field in the supplied catalog");
    }

    private static ObjectNode stringField(ObjectNode catalog) {
        return firstOfType(catalog, "string");
    }

    private static ObjectNode codedField(ObjectNode catalog) {
        return firstOfType(catalog, "coded");
    }

    private static ObjectNode numericField(ObjectNode catalog) {
        return firstOfType(catalog, "integer");
    }
}
