package com.caseintake.fixture;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.extraction.DocumentExtractor;
import com.caseintake.extraction.DocumentExtractor.ExtractionResult;
import com.caseintake.extraction.ExtractionException;
import com.caseintake.extraction.ExtractionPrompt;
import com.caseintake.llm.AttemptListener;
import com.caseintake.llm.ModelCallExecutor;
import com.caseintake.output.OutputJson;
import com.caseintake.provenance.DocumentText;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Extracts one document from a recording or from a live, recorded call, by {@link Mode}. Both paths end in the
 * same {@link DocumentExtractor} work: replay feeds the recorded exchange through a {@link ReplayProvider}, live
 * feeds the provider's fresh exchange, and from decoding on nothing differs.
 *
 * <p>It does not discover documents, lock, or write manifests: that is the pipeline (Checkpoint 9).
 */
public final class RecordedExtractor {

    public enum Mode {
        /** Recordings only; never calls the model. A missing or unusable recording is an error. */
        REPLAY,
        /** A usable recording if there is one; otherwise one live, recorded call. */
        RECORD_MISSING,
        /** Always a live, recorded call; the selection moves only if the new answer is accepted. */
        REFRESH
    }

    public enum Source { REPLAYED, LIVE }

    /**
     * @param attempt the recorded attempt the result comes from (the selected one)
     * @param notes   why a live call was made, or which drift replay found; for the run report
     */
    public record Outcome(ExtractionResult result, Source source, String callId, int attempt, List<String> notes) {
    }

    private final FieldCatalog catalog;
    private final String catalogSha256;
    private final FixtureStore store;
    private final Mode mode;
    private final FixtureRecorder recorder;
    private final Function<AttemptListener, ModelCallExecutor> liveExecutorFactory;
    private ModelCallExecutor liveExecutor;

    private RecordedExtractor(FieldCatalog catalog, String catalogSha256, FixtureStore store, Mode mode,
                              Function<AttemptListener, ModelCallExecutor> liveExecutorFactory) {
        this.catalog = Objects.requireNonNull(catalog);
        this.catalogSha256 = Objects.requireNonNull(catalogSha256);
        this.store = Objects.requireNonNull(store);
        this.mode = mode;
        this.recorder = new FixtureRecorder(store);
        this.liveExecutorFactory = liveExecutorFactory;
    }

    /** Replay only. It has no provider at all, so it cannot reach the network. */
    public static RecordedExtractor replay(FieldCatalog catalog, String catalogSha256, FixtureStore store) {
        return new RecordedExtractor(catalog, catalogSha256, store, Mode.REPLAY, null);
    }

    /**
     * Record-missing or refresh. The factory builds the live executor around the recorder it is given (e.g.
     * {@code LlmProviderFactory::createExecutor}); it is called only when the first live call is needed, so a run
     * that finds every recording needs no key.
     */
    public static RecordedExtractor live(FieldCatalog catalog, String catalogSha256, FixtureStore store, Mode mode,
                                         Function<AttemptListener, ModelCallExecutor> liveExecutorFactory) {
        if (mode == Mode.REPLAY) {
            throw new IllegalArgumentException("use replay(...) for REPLAY");
        }
        return new RecordedExtractor(catalog, catalogSha256, store, mode, Objects.requireNonNull(liveExecutorFactory));
    }

    public Mode mode() {
        return mode;
    }

    /** Extracts and returns the result; writes nothing but fixtures. */
    public Outcome extract(String documentId, DocumentText document)
            throws ExtractionException, FixtureException, IOException {
        CallContext context = CallContext.ofExtraction(documentId, document, catalog, catalogSha256,
                ExtractionPrompt.request(catalog, documentId, document));
        List<String> notes = new ArrayList<>();
        if (mode != Mode.REFRESH) {
            FixtureCompatibility.Result found = FixtureCompatibility.check(store, context);
            if (found.usable()) {
                return replay(documentId, document, context, found);
            }
            if (mode == Mode.REPLAY) {
                throw new FixtureException(context.callId(), found.problems());
            }
            notes.add("live call: " + String.join("; ", found.problems()));
        } else {
            notes.add("live call: refresh");
        }
        return live(documentId, document, context, notes);
    }

    /**
     * Extracts and writes the output file atomically. On any failure the file is left as it was, so an earlier
     * valid output survives a failed call or a rejected answer.
     */
    public Outcome extractTo(Path outputFile, String documentId, DocumentText document)
            throws ExtractionException, FixtureException, IOException {
        Outcome outcome = extract(documentId, document);
        AtomicFiles.replace(outputFile, OutputJson.write(outcome.result().assembly().output()));
        return outcome;
    }

    private Outcome replay(String documentId, DocumentText document, CallContext context,
                           FixtureCompatibility.Result found) throws ExtractionException {
        RecordedAttempt attempt = found.attempt().orElseThrow();
        ReplayProvider provider = new ReplayProvider(attempt.exchange(), found.decoder().orElseThrow());
        ExtractionResult result = new DocumentExtractor(catalog, ModelCallExecutor.singleAttempt(provider))
                .extract(documentId, document);
        return new Outcome(result, Source.REPLAYED, context.callId(), attempt.number(), found.notes());
    }

    private Outcome live(String documentId, DocumentText document, CallContext context, List<String> notes)
            throws ExtractionException, FixtureException, IOException {
        recorder.begin(context);
        ExtractionResult result = new DocumentExtractor(catalog, liveExecutor()).extract(documentId, document);
        int accepted = recorder.succeeded(context.callId()).orElseThrow(() -> new IllegalStateException(
                context.callId() + ": the accepted answer was not recorded; the provider did not report its exchange"));
        store.select(context.callId(), accepted); // only now: the whole pipeline accepted this answer
        return new Outcome(result, Source.LIVE, context.callId(), accepted, notes);
    }

    private synchronized ModelCallExecutor liveExecutor() {
        if (liveExecutor == null) {
            liveExecutor = liveExecutorFactory.apply(recorder);
        }
        return liveExecutor;
    }
}
