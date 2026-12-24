package com.caseintake.llm;

import java.util.List;

/**
 * Thrown by a {@link ModelCallExecutor.ResponseHandler} when a finished answer cannot be used as a whole, e.g. it
 * is not the JSON the schema asked for. The executor may then try again; a problem inside the answer that the
 * caller can handle (one bad field) must not be reported this way.
 */
public class ResponseRejectedException extends Exception {

    private final List<String> problems;

    public ResponseRejectedException(List<String> problems, Throwable cause) {
        super(String.join("; ", problems), cause);
        this.problems = List.copyOf(problems);
    }

    public List<String> problems() {
        return problems;
    }
}
