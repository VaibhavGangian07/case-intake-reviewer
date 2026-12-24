package com.caseintake.catalog;

import java.util.List;

/** The catalog file cannot be read or does not have the structure the pipeline relies on. */
public class CatalogException extends RuntimeException {

    private final List<String> problems;

    public CatalogException(String source, List<String> problems) {
        super("Invalid field catalog " + source + ":\n  - " + String.join("\n  - ", problems));
        this.problems = List.copyOf(problems);
    }

    public CatalogException(String source, String problem, Throwable cause) {
        super("Invalid field catalog " + source + ": " + problem, cause);
        this.problems = List.of(problem);
    }

    /** Every problem found, so a broken catalog can be fixed in one pass. */
    public List<String> problems() {
        return problems;
    }
}
