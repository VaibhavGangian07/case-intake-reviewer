package com.caseintake.fixture;

import com.caseintake.llm.RawExchange;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The {@code fixtures/} directory. A logical call {@code D01/extract} lives in {@code fixtures/D01/extract/}:
 * <pre>
 * attempt-0001.json   every attempt ever made, in order; never changed or overwritten
 * attempt-0002.json
 * selected.json       which attempt was accepted; replaced atomically
 * </pre>
 * One writer at a time: the pipeline's lock (Checkpoint 9) keeps two runs from numbering attempts at once.
 */
public final class FixtureStore {

    public static final String SELECTED = "selected.json";

    private static final Pattern CALL_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]*/[a-z][a-z0-9-]*");
    private static final Pattern ATTEMPT_FILE = Pattern.compile("attempt-(\\d{4,})\\.json");

    private final Path root;

    public FixtureStore(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public Path root() {
        return root;
    }

    /** The directory of a call; the id must look like {@code D01/extract}, so it cannot leave the root. */
    public Path directory(String callId) {
        if (!CALL_ID.matcher(callId).matches()) {
            throw new IllegalArgumentException("not a call id: " + callId);
        }
        return root.resolve(callId);
    }

    /** Numbers of the call's recorded attempts, ascending. Temporary files of interrupted writes are not counted. */
    public List<Integer> attempts(String callId) throws IOException {
        Path dir = directory(callId);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(f -> ATTEMPT_FILE.matcher(f.getFileName().toString()))
                    .filter(Matcher::matches)
                    .map(m -> Integer.parseInt(m.group(1)))
                    .sorted()
                    .toList();
        }
    }

    /** Records a new attempt under the next free number and returns it. Never overwrites an earlier attempt. */
    public RecordedAttempt append(CallContext context, RawExchange exchange) throws IOException {
        List<Integer> existing = attempts(context.callId());
        int number = existing.isEmpty() ? 1 : existing.get(existing.size() - 1) + 1;
        RecordedAttempt attempt = new RecordedAttempt(number, context, exchange);
        AtomicFiles.createNew(directory(context.callId()).resolve(attempt.fileName()), FixtureJson.writeAttempt(attempt));
        return attempt;
    }

    public byte[] attemptBytes(String callId, int number) throws IOException {
        return Files.readAllBytes(directory(callId).resolve(RecordedAttempt.fileName(number)));
    }

    public RecordedAttempt attempt(String callId, int number) throws FixtureException {
        try {
            return FixtureJson.readAttempt(attemptBytes(callId, number));
        } catch (IOException e) {
            throw new FixtureException(callId, List.of(RecordedAttempt.fileName(number) + " cannot be read: " + e.getMessage()), e);
        }
    }

    /** The selected pointer, or empty if no attempt was accepted yet. */
    public Optional<SelectedPointer> selected(String callId) throws FixtureException {
        Path file = directory(callId).resolve(SELECTED);
        try {
            return Optional.of(FixtureJson.readSelected(Files.readAllBytes(file)));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            throw new FixtureException(callId, List.of(SELECTED + " cannot be read: " + e.getMessage()), e);
        }
    }

    /** Points {@code selected.json} at an attempt. Call only after its answer was accepted. */
    public SelectedPointer select(String callId, int number) throws IOException, FixtureException {
        byte[] bytes = attemptBytes(callId, number);
        RecordedAttempt attempt = attempt(callId, number);
        SelectedPointer pointer = new SelectedPointer(callId, attempt.fileName(), Sha256.of(bytes),
                attempt.exchange().provider(), attempt.exchange().model(), attempt.context().contractVersion(),
                attempt.context().documentSha256());
        AtomicFiles.replace(directory(callId).resolve(SELECTED), FixtureJson.writeSelected(pointer));
        return pointer;
    }
}
