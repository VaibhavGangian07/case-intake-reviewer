package com.caseintake.extraction;

import java.util.List;

/**
 * The model's answer cannot be used as a whole: not JSON, or not the shape the schema asked for at the document,
 * candidate or criterion level. Such a document is a failure, never an empty result.
 */
public class UnusableResponseException extends Exception {

    private final List<String> problems;

    public UnusableResponseException(List<String> problems) {
        super("The model's answer is unusable: " + String.join("; ", problems));
        this.problems = List.copyOf(problems);
    }

    public List<String> problems() {
        return problems;
    }
}
