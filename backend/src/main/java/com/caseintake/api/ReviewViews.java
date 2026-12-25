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

    /**
     * One entry of {@code GET /api/documents}. {@code case_count} and {@code flags} are null without an output.
     * Without a text version, {@code text_available} is false, {@code source_file} names the file the document exists
     * as (its title too), and {@code recording_usable} is false: such a document is never sent to the model.
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record DocumentSummary(String id, String title, boolean stretch, boolean textAvailable, String sourceFile,
                                  Integer caseCount, List<String> flags,
                                  OutputStatus outputStatus, String runStatus, boolean recordingUsable,
                                  boolean drift) {
    }

    /**
     * {@code GET /api/documents/{id}}. Provenance offsets in {@code output} count Unicode code points in
     * {@code text}, as the output schema and the checker do ({@code text[start:end]} in Python). JavaScript strings
     * index UTF-16 code units, where a character outside the Basic Multilingual Plane (an emoji, say) takes two, so
     * a client must convert offsets before slicing or highlighting {@code text}. In the supplied documents every
     * character is ASCII and the two counts agree, but a client should not rely on that.
     *
     * <p>Without a text version ({@code text_available} false), {@code text} and {@code recording} are null: the
     * document's file is never read, and it is never sent to the model.
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record DocumentDetail(String id, String title, boolean stretch, boolean textAvailable, String sourceFile,
                                 String text, JsonNode output,
                                 OutputStatus outputStatus, List<Problem> outputProblems, RunStatus run,
                                 Recording recording) {
    }

    /** {@code GET /api/health}. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Health(String status, String catalogVersion, int documents) {
    }

    /**
     * {@code out/duplicates.json} as written, judged against schema/duplicates.schema.json, with how each pair of
     * documents in a group compares by the current outputs. The file is never changed; the comparison is beside it.
     *
     * @param status   {@code valid}, {@code missing} (no file: duplicates not detected yet) or {@code malformed}
     * @param problems why the file is malformed, or what in it does not match the documents
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Duplicates(String status, List<String> problems, List<DuplicateGroup> groups) {
    }

    /** A group as the file lists it, and the comparison of each pair of its documents. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record DuplicateGroup(List<String> documentIds, String confidence, String reason, List<CasePair> pairs) {
    }

    /**
     * The two cases of two documents that best match. {@code supported}: whether the current outputs still meet the
     * duplicate rules (false when an output changed after the file was written, or the file was edited by hand).
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record CasePair(CaseSide first, CaseSide second, boolean supported, String confidence,
                           List<FieldPair> fields) {
    }

    /** A case of a document: the UI loads the document for its text and the case's values and quotes. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record CaseSide(String documentId, String title, int caseIndex, String label) {
    }

    /**
     * How one catalog field compares: {@code same}, {@code overlap} (lists sharing some items), {@code different},
     * {@code only_first}, {@code only_second} or {@code neither} (no value extracted on either side).
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record FieldPair(String fieldId, String agreement, List<String> shared) {
    }

    /** The body of every error response. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ApiError(String error, String message) {
    }
}
