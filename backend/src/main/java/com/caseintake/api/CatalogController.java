package com.caseintake.api;

import com.caseintake.api.ReviewViews.Health;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The catalog the UI renders from, and whether the data can be served at all. */
@RestController
@RequestMapping("/api")
public class CatalogController {

    private final ReviewData data;

    public CatalogController(ReviewData data) {
        this.data = data;
    }

    /** 200 when the catalog and the documents load; 503 otherwise. */
    @GetMapping("/health")
    public Health health() {
        return data.health();
    }

    /** The catalog file, unchanged. */
    @GetMapping("/catalog")
    public JsonNode catalog() {
        return data.catalogJson();
    }
}
