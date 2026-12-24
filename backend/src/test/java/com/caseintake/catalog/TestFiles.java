package com.caseintake.catalog;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Locates the supplied files from wherever Maven or the IDE runs the tests. */
final class TestFiles {

    static final JsonMapper JSON = JsonMapper.builder().build();

    private TestFiles() {
    }

    /** The repository root: the nearest folder above the working directory that holds the supplied catalog. */
    static Path repoRoot() {
        for (Path p = Path.of("").toAbsolutePath(); p != null; p = p.getParent()) {
            if (Files.exists(p.resolve("catalog/field_catalog.json"))) {
                return p;
            }
        }
        throw new IllegalStateException("catalog/field_catalog.json not found above " + Path.of("").toAbsolutePath());
    }

    static Path suppliedCatalog() {
        return repoRoot().resolve("catalog/field_catalog.json");
    }

    /** A fresh, editable copy of the supplied catalog's JSON. The file itself is never written. */
    static ObjectNode suppliedCatalogJson() {
        try {
            return (ObjectNode) JSON.readTree(suppliedCatalog().toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static byte[] bytes(ObjectNode json) {
        try {
            return JSON.writeValueAsBytes(json);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
