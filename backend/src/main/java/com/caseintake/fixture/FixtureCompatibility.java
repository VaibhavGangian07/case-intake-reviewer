package com.caseintake.fixture;

import com.caseintake.llm.ResponseDecoder;
import com.caseintake.llm.config.LlmProviderFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Decides whether a call's selected recording may answer the call now.
 *
 * <p>Hard requirements, any failure makes the recording unusable: a selected attempt exists, its file is the one
 * that was selected (same SHA-256), it was made for the same document bytes and the same response contract, it has
 * a response, and its provider has a decoder. Catalog, prompt and schema changes are only reported: replay checks
 * every recorded value against the current catalog, so drift there shows in the output, not as a failure.
 */
public final class FixtureCompatibility {

    /**
     * @param attempt  the usable recording; empty if there is none
     * @param decoder  its provider's decoder, when usable
     * @param problems why there is no usable recording
     * @param notes    drift that does not prevent reuse
     */
    public record Result(Optional<RecordedAttempt> attempt, Optional<ResponseDecoder> decoder, List<String> problems,
                         List<String> notes) {
        public boolean usable() {
            return attempt.isPresent();
        }
    }

    private FixtureCompatibility() {
    }

    public static Result check(FixtureStore store, CallContext current) {
        String callId = current.callId();
        SelectedPointer pointer;
        try {
            Optional<SelectedPointer> selected = store.selected(callId);
            if (selected.isEmpty()) {
                return unusable("no recording is selected for " + callId);
            }
            pointer = selected.get();
        } catch (FixtureException e) {
            return unusable(e.problems());
        }
        if (!callId.equals(pointer.callId())) {
            return unusable(FixtureStore.SELECTED + " belongs to " + pointer.callId() + ", not " + callId);
        }
        int number;
        try {
            number = Integer.parseInt(pointer.attempt().replaceAll("^attempt-(\\d+)\\.json$", "$1"));
        } catch (NumberFormatException e) {
            return unusable(FixtureStore.SELECTED + " names '" + pointer.attempt() + "', not an attempt file");
        }
        RecordedAttempt attempt;
        try {
            byte[] bytes = store.attemptBytes(callId, number);
            if (!Sha256.of(bytes).equals(pointer.attemptSha256())) {
                return unusable(pointer.attempt() + " changed after it was selected (SHA-256 differs)");
            }
            attempt = store.attempt(callId, number);
        } catch (IOException e) {
            return unusable(pointer.attempt() + " cannot be read: " + e.getMessage());
        } catch (FixtureException e) {
            return unusable(e.problems());
        }

        List<String> problems = new ArrayList<>();
        CallContext recorded = attempt.context();
        if (!recorded.callId().equals(callId)) {
            problems.add(attempt.fileName() + " was recorded for " + recorded.callId());
        }
        if (!recorded.documentSha256().equals(current.documentSha256())) {
            problems.add("the document changed since it was recorded (SHA-256 " + shortHash(recorded.documentSha256())
                    + " recorded, " + shortHash(current.documentSha256()) + " now)");
        }
        if (!recorded.contractVersion().equals(current.contractVersion())) {
            problems.add("the recording answers response contract '" + recorded.contractVersion()
                    + "', this build expects '" + current.contractVersion() + "'");
        }
        if (attempt.exchange().response().isEmpty()) {
            problems.add(attempt.fileName() + " has no response");
        }
        Optional<ResponseDecoder> decoder = LlmProviderFactory.decoderFor(attempt.exchange().provider());
        if (decoder.isEmpty()) {
            problems.add("no decoder for provider '" + attempt.exchange().provider() + "'");
        }
        if (!problems.isEmpty()) {
            return new Result(Optional.empty(), Optional.empty(), problems, List.of());
        }

        List<String> notes = new ArrayList<>();
        if (!recorded.catalogSha256().equals(current.catalogSha256())) {
            notes.add("the catalog changed since recording (" + recorded.catalogVersion() + " -> " + current.catalogVersion()
                    + "); recorded values are checked against the current catalog");
        }
        if (!recorded.promptSha256().equals(current.promptSha256())) {
            notes.add("the prompt changed since recording");
        }
        if (!recorded.schemaSha256().equals(current.schemaSha256())) {
            notes.add("the response schema changed since recording");
        }
        return new Result(Optional.of(attempt), decoder, List.of(), notes);
    }

    private static Result unusable(String problem) {
        return unusable(List.of(problem));
    }

    private static Result unusable(List<String> problems) {
        return new Result(Optional.empty(), Optional.empty(), problems, List.of());
    }

    private static String shortHash(String sha256) {
        return sha256.length() > 12 ? sha256.substring(0, 12) : sha256;
    }
}
