package com.caseintake.api;

import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;
import java.util.Locale;

/**
 * The API's response shapes. The extraction output itself is never one of these: it is served as the committed
 * JSON, untouched, inside {@link DocumentDetail#output()}. Everything else here describes that output and how it
 * came about, beside it, so nothing is ever added to or changed in the output contract.
 */
public final class ReviewViews {

    private ReviewViews() {
    }

    /** What the committed {@code out/<id>.json} is, judged against the current catalog and the document. */
    public enum OutputStatus {
        /** Passes the whole output contract. */
        VALID,
        /** Fits the schema but breaks the rest of the contract, e.g. a catalog field is missing or a quote does not
         *  match the text. The output is still served; {@code output_problems} say where. */
        INVALID,
        /** Not JSON, or not the schema's shape. Not served: there is no shape to render. */
        MALFORMED,
        /** There is no output file. */
        MISSING;

        @JsonValue
        public String json() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** One place where the output breaks the contract; {@code path} is a JSON Pointer into the output. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Problem(String path, String message) {
    }

    /**
     * The pipeline's status file {@code out-meta/<id>.json}, as the last run wrote it. {@code status} is the
     * file's {@code ok} or {@code failed}, or {@code missing} (no file) or {@code unreadable} (not a status file);
     * in the last two cases the other values are null and {@code problems} says why.
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record RunStatus(String status, Boolean outputWritten, String mode, String source, String fixture,
                            String catalogVersion, List<String> notes, List<String> problems) {

        public static final String MISSING = "missing";
        public static final String UNREADABLE = "unreadable";

        static RunStatus absent(String status, List<String> problems) {
            return new RunStatus(status, null, null, null, null, null, List.of(), problems);
        }
    }

    /**
     * The selected recording, checked now against the current document, catalog, prompt and response schema, as
     * replay would check it. {@code usable} false means replay could not run from it ({@code problems} say why);
     * {@code drift} lists what changed since it was recorded without preventing replay, for example
     * "the prompt changed since recording".
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Recording(String fixture, boolean usable, List<String> drift, List<String> problems) {
    }

    /** One entry of {@code GET /api/documents}. {@code case_count} and {@code flags} are null without an output. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record DocumentSummary(String id, String title, boolean stretch, Integer caseCount, List<String> flags,
                                  OutputStatus outputStatus, String runStatus, boolean recordingUsable,
                                  boolean drift) {
    }

    /**
     * {@code GET /api/documents/{id}}. Provenance offsets in {@code output} count Unicode code points in
     * {@code text}, as the output schema and the checker do ({@code text[start:end]} in Python). JavaScript strings
     * index UTF-16 code units, where a character outside the Basic Multilingual Plane (an emoji, say) takes two, so
     * a client must convert offsets before slicing or highlighting {@code text}. In the supplied documents every
     * character is ASCII and the two counts agree, but a client should not rely on that.
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record DocumentDetail(String id, String title, boolean stretch, String text, JsonNode output,
                                 OutputStatus outputStatus, List<Problem> outputProblems, RunStatus run,
                                 Recording recording) {
    }

    /** {@code GET /api/health}. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Health(String status, String catalogVersion, int documents) {
    }

    /** The body of every error response. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ApiError(String error, String message) {
    }
}
