package com.caseintake.catalog;

import java.util.List;

/**
 * One field of the catalog. Everything the pipeline, the validation and the UI know about a field comes from here.
 *
 * @param options    allowed codes, in catalog order; empty unless the type is coded or coded_multi
 * @param validation pattern and limits; {@link FieldValidation#NONE} when the catalog sets none
 * @param guidance   extraction guidance for the model and the reviewer; null when the catalog gives none
 */
public record FieldDefinition(
        String id,
        String label,
        String section,
        FieldType type,
        List<FieldOption> options,
        FieldValidation validation,
        String guidance) {

    public FieldDefinition {
        options = List.copyOf(options);
    }

    public boolean hasOptionCode(String code) {
        return options.stream().anyMatch(o -> o.code().equals(code));
    }
}
