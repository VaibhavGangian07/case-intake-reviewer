package com.caseintake.pipeline;

import com.caseintake.fixture.RecordedExtractor.Source;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * What one pipeline run did, document by document, and the exit code that follows from it.
 *
 * @param unsupported   selected documents with no text version: never sent to the model, written as
 *                      {@code unsupported_format} with no cases, and listed in {@code documents} too
 * @param setupProblems why the run could not start or had to stop (exit code 2)
 * @param duplicates    what became of {@code out/duplicates.json}; null when the run did not get that far
 */
public record PipelineReport(String mode, List<DocumentReport> documents, List<String> unsupported,
                             List<String> setupProblems, String duplicates) {

    public enum Status {
        /** Output written. */
        OK,
        /** No output written; an earlier output, if any, is kept. */
        FAILED,
        /** Not reached because the run stopped on a setup problem. */
        NOT_PROCESSED
    }

    /**
     * @param source   where the answer came from, when processed
     * @param fixture  the recorded attempt the output comes from, e.g. {@code D01/extract/attempt-0001.json}
     * @param notes    why a live call was made, or catalog drift found on replay
     * @param problems why the document failed
     */
    public record DocumentReport(String documentId, Status status, Optional<Source> source, Optional<String> fixture,
                                 List<String> notes, List<String> problems) {
    }

    public static PipelineReport setupFailure(String mode, String problem) {
        return new PipelineReport(mode, List.of(), List.of(), List.of(problem), null);
    }

    public int exitCode() {
        if (!setupProblems.isEmpty()) return PipelineLauncher.EXIT_USAGE;
        if (documents.stream().anyMatch(d -> d.status() != Status.OK)) return PipelineLauncher.EXIT_FAILED;
        return PipelineLauncher.EXIT_OK;
    }

    public long count(Status status) {
        return documents.stream().filter(d -> d.status() == status).count();
    }

    /** A human-readable summary, one line per document. */
    public List<String> lines() {
        List<String> lines = new ArrayList<>();
        lines.add("pipeline (" + mode + "): " + count(Status.OK) + " ok, " + count(Status.FAILED) + " failed"
                + (count(Status.NOT_PROCESSED) > 0 ? ", " + count(Status.NOT_PROCESSED) + " not processed" : "")
                + (unsupported.isEmpty() ? "" : ", " + unsupported.size() + " unsupported"));
        for (DocumentReport d : documents) {
            String how = d.source().map(s -> s.name().toLowerCase(Locale.ROOT)).orElse("-")
                    + d.fixture().map(f -> " " + f).orElse("");
            lines.add("  " + d.documentId() + "  " + d.status() + "  " + how);
            d.notes().forEach(n -> lines.add("      note: " + n));
            d.problems().forEach(p -> lines.add("      problem: " + p));
        }
        if (duplicates != null) lines.add("duplicates: " + duplicates);
        setupProblems.forEach(p -> lines.add("setup error: " + p));
        return lines;
    }
}
