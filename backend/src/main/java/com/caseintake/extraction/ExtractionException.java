package com.caseintake.extraction;

import java.util.List;

/**
 * A document that could not be extracted. The pipeline records it as a failure; it never writes an empty result
 * in its place. The message is safe to log.
 */
public class ExtractionException extends Exception {

    /** Where the extraction stopped. */
    public enum Stage {
        /** The provider gave no finished answer: transport, HTTP, rate limit, incomplete or empty. */
        MODEL_CALL,
        /** The answer is not the JSON the schema asked for. */
        UNUSABLE_RESPONSE,
        /** The assembled output breaks the output contract: a bug, never written. */
        OUTPUT_INVALID
    }

    private final Stage stage;
    private final List<String> problems;

    public ExtractionException(Stage stage, String documentId, List<String> problems, Throwable cause) {
        super(documentId + ": " + describe(stage) + ": " + String.join("; ", problems), cause);
        this.stage = stage;
        this.problems = List.copyOf(problems);
    }

    public Stage stage() {
        return stage;
    }

    public List<String> problems() {
        return problems;
    }

    private static String describe(Stage stage) {
        return switch (stage) {
            case MODEL_CALL -> "the model call failed";
            case UNUSABLE_RESPONSE -> "the model's answer is unusable";
            case OUTPUT_INVALID -> "the output breaks the contract";
        };
    }
}
