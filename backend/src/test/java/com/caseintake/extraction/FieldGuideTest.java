package com.caseintake.extraction;

import com.caseintake.catalog.CatalogSection;
import com.caseintake.catalog.FieldCatalog;
import com.caseintake.catalog.FieldDefinition;
import com.caseintake.catalog.FieldOption;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static com.caseintake.extraction.ExtractionFixtures.CATALOG;
import static org.assertj.core.api.Assertions.assertThat;

/** The guide is generated from the catalog; every assertion reads the catalog, none names a field. */
class FieldGuideTest {

    private final String guide = FieldGuide.render(CATALOG);

    @Test
    void listsEveryFieldOnceInCatalogOrderUnderItsSection() {
        for (CatalogSection section : CATALOG.sections()) {
            assertThat(guide).contains("## " + section.label());
        }
        for (CatalogSection section : CATALOG.sections()) {
            int heading = guide.indexOf("## " + section.label());
            int next = CATALOG.sections().stream().map(s -> guide.indexOf("## " + s.label()))
                    .filter(i -> i > heading).min(Integer::compare).orElse(guide.length());
            for (FieldDefinition f : CATALOG.fields()) {
                int at = guide.indexOf("- " + f.id() + " (");
                if (f.section().equals(section.id())) {
                    assertThat(at).as(f.id()).isBetween(heading, next);
                }
            }
        }
        for (FieldDefinition f : CATALOG.fields()) {
            String entry = "- " + f.id() + " (" + f.label() + "). Type " + f.type().jsonName() + ":";
            assertThat(guide).contains(entry);
            assertThat(guide.indexOf(entry)).isEqualTo(guide.lastIndexOf(entry));
        }
    }

    @Test
    void carriesOptionsWithLabelsRulesAndGuidance() {
        for (FieldDefinition f : CATALOG.fields()) {
            String entry = line(f);
            for (FieldOption o : f.options()) {
                assertThat(entry).as(f.id()).contains(o.code() + " (" + o.label() + ")");
            }
            if (f.validation().pattern() != null) {
                assertThat(entry).contains("Must match the regular expression " + f.validation().pattern().source());
            }
            if (f.validation().min() != null) assertThat(entry).contains("Minimum " + f.validation().min().text());
            if (f.validation().max() != null) assertThat(entry).contains("Maximum " + f.validation().max().text());
            if (f.guidance() != null) assertThat(entry).contains("Guidance: " + f.guidance());
        }
    }

    @Test
    void saysTheExclusiveCodeStandsAloneOnlyWhereItIsAnOption() {
        for (FieldDefinition f : CATALOG.fields()) {
            assertThat(line(f).contains("stands alone")).as(f.id()).isEqualTo(f.hasOptionCode("none") && f.type().name().equals("CODED_MULTI"));
        }
    }

    @Test
    void followsACatalogChangeWithoutCodeChanges() {
        ObjectNode json = ExtractionFixtures.catalogJson();
        ArrayNode fields = (ArrayNode) json.get("fields");
        String section = json.get("sections").get(2).get("id").asText();
        ObjectNode added = fields.addObject().put("id", "action_taken").put("label", "Action taken")
                .put("section", section).put("type", "coded").put("guidance", "What was done with the suspect drug.");
        added.putArray("options").addObject().put("code", "withdrawn").put("label", "Drug withdrawn");
        ((ArrayNode) added.get("options")).addObject().put("code", "dose_reduced").put("label", "Dose reduced");
        fields.addObject().put("id", "batch_number").put("label", "Batch").put("section", section).put("type", "string")
                .putObject("validation").put("pattern", "^[A-Z0-9]{4,12}$");
        String removed = fields.remove(0).get("id").asText();
        ((ObjectNode) fields.get(0)).put("label", "Relabelled field");

        FieldCatalog changed = ExtractionFixtures.catalog(json);
        String newGuide = FieldGuide.render(changed);

        assertThat(newGuide).contains("- action_taken (Action taken). Type coded: exactly one of these codes as a JSON string: "
                + "withdrawn (Drug withdrawn), dose_reduced (Dose reduced). Guidance: What was done with the suspect drug.");
        assertThat(newGuide).contains("- batch_number (Batch). Type string: a JSON string. Must match the regular expression ^[A-Z0-9]{4,12}$.");
        assertThat(newGuide).doesNotContain("- " + removed + " (");
        assertThat(newGuide).contains("(Relabelled field)");
        assertThat(ExtractionPrompt.systemInstruction(changed)).contains(newGuide);
    }

    private String line(FieldDefinition f) {
        int start = guide.indexOf("- " + f.id() + " (");
        int end = guide.indexOf('\n', start);
        return guide.substring(start, end < 0 ? guide.length() : end);
    }
}
