package com.caseintake.catalog;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The loaded field catalog: the single source of truth for field ids, types, options and validation.
 * Created only by {@link CatalogLoader}, which has already checked its structure.
 *
 * @param statuses         status name to its definition, in catalog order
 * @param confidenceLevels in catalog order
 * @param fields           in catalog order, which is also the order the UI and prompt use
 */
public record FieldCatalog(
        String version,
        String description,
        Map<String, String> statuses,
        List<String> confidenceLevels,
        List<CatalogSection> sections,
        List<FieldDefinition> fields) {

    public FieldCatalog {
        statuses = Collections.unmodifiableMap(new LinkedHashMap<>(statuses));
        confidenceLevels = List.copyOf(confidenceLevels);
        sections = List.copyOf(sections);
        fields = List.copyOf(fields);
    }

    public Optional<FieldDefinition> field(String id) {
        return fields.stream().filter(f -> f.id().equals(id)).findFirst();
    }
}
