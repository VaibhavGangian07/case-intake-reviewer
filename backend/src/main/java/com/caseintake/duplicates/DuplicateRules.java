package com.caseintake.duplicates;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Which catalog sections hold what a duplicate must share: the patient, the suspect drug and the reaction. Sections,
 * not fields: the fields in them, and their types, still come from the catalog alone.
 */
@ConfigurationProperties("app.duplicates")
public record DuplicateRules(@DefaultValue("patient") String patientSection,
                             @DefaultValue("drug") String drugSection,
                             @DefaultValue("event") String eventSection) {

    public static final DuplicateRules DEFAULT = new DuplicateRules("patient", "drug", "event");
}
