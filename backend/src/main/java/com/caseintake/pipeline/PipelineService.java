package com.caseintake.pipeline;

import com.caseintake.catalog.CatalogException;
import com.caseintake.catalog.CatalogLoader;
import com.caseintake.catalog.FieldCatalog;
import com.caseintake.duplicates.DuplicateDetector;
import com.caseintake.duplicates.DuplicateDetector.Group;
import com.caseintake.duplicates.DuplicateRules;
import com.caseintake.extraction.ExtractionException;
import com.caseintake.fixture.AtomicFiles;
import com.caseintake.fixture.FixtureException;
import com.caseintake.fixture.FixtureStore;
import com.caseintake.fixture.RecordedAttempt;
import com.caseintake.fixture.RecordedExtractor;
import com.caseintake.fixture.RecordedExtractor.Mode;
import com.caseintake.fixture.RecordedExtractor.Outcome;
import com.caseintake.fixture.Sha256;
import com.caseintake.fixture.StableJson;
import com.caseintake.llm.AttemptListener;
import com.caseintake.llm.LlmProvider;
import com.caseintake.llm.ModelCallExecutor;
import com.caseintake.llm.Sleeper;
import com.caseintake.llm.config.LlmProviderFactory;
import com.caseintake.output.ExtractionOutput;
import com.caseintake.output.OutputJson;
import com.caseintake.output.OutputSchemaValidator;
import com.caseintake.pipeline.DocumentDiscovery.Discovery;
import com.caseintake.pipeline.DocumentDiscovery.SourceDocument;
import com.caseintake.pipeline.PipelineReport.DocumentReport;
import com.caseintake.pipeline.PipelineReport.Status;
import com.caseintake.provenance.DocumentText;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * One extraction pass over the documents: lock, load the catalog, find the documents, and extract each one from
 * its recording or a live, recorded call ({@link RecordedExtractor}), writing {@code out/<id>.json} atomically and
 * a status file {@code out-meta/<id>.json}.
 *
 * <p>Live calls go through one {@link ModelCallExecutor} per run, built by {@link LlmProviderFactory} from
 * {@code app.llm.*}: every document shares its requests-per-minute limiter, daily token budget and retry policy.
 * The executor is created on the first live call only, so a run that replays everything needs no key.
 *
 * <p>A failed document keeps its previous output and does not stop the others; a setup problem (lock held,
 * catalog unreadable, documents missing, key missing when a call is needed) stops the run.
 */
public final class PipelineService {

    private final DuplicateRules duplicateRules;
    private final LlmProviderFactory llmFactory;
    private final LiveProviderSource providers;
    private final Clock clock;
    private final Sleeper sleeper;

    /** Stops the run: the setup, not a document, is wrong. */
    static final class SetupException extends RuntimeException {
        SetupException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public PipelineService(LlmProviderFactory llmFactory, LiveProviderSource providers, Clock clock, Sleeper sleeper,
                           DuplicateRules duplicateRules) {
        this.duplicateRules = duplicateRules;
        this.llmFactory = llmFactory;
        this.providers = providers;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    public PipelineReport run(PipelineOptions options) {
        String mode = PipelineOptions.modeName(options.mode());
        Optional<PipelineLock> lock;
        try {
            lock = PipelineLock.tryAcquire(options.runDir());
        } catch (IOException e) {
            return PipelineReport.setupFailure(mode, "cannot open the lock file in " + options.runDir() + ": " + e.getMessage());
        }
        if (lock.isEmpty()) {
            return PipelineReport.setupFailure(mode, "another pipeline run holds " + options.runDir().resolve(PipelineLock.FILE));
        }
        try (PipelineLock held = lock.get()) {
            return runLocked(options, mode);
        } catch (IOException e) {
            return PipelineReport.setupFailure(mode, "cannot release the pipeline lock: " + e.getMessage());
        }
    }

    /** The flag for a document the pipeline cannot process (output schema's recommended value). */
    public static final String UNSUPPORTED_FORMAT = "unsupported_format";
    static final String UNSUPPORTED_NOTE = "there is no text version of this document, so it was not sent to the model;"
            + " written as unsupported_format with no cases";

    private PipelineReport runLocked(PipelineOptions options, String mode) {
        FieldCatalog catalog;
        String catalogSha;
        Discovery discovery;
        try {
            catalog = CatalogLoader.load(options.catalogPath());
            catalogSha = Sha256.ofFile(options.catalogPath());
            discovery = DocumentDiscovery.discover(options.documentsDir(), options.includeStretch(), options.only());
        } catch (CatalogException e) {
            return PipelineReport.setupFailure(mode, "catalog: " + e.getMessage());
        } catch (DocumentDiscovery.DiscoveryException e) {
            return PipelineReport.setupFailure(mode, e.getMessage());
        } catch (IOException e) {
            return PipelineReport.setupFailure(mode, "cannot read " + e.getMessage());
        }

        FixtureStore store = new FixtureStore(options.fixturesDir());
        RecordedExtractor extractor = options.mode() == Mode.REPLAY
                ? RecordedExtractor.replay(catalog, catalogSha, store)
                : RecordedExtractor.live(catalog, catalogSha, store, options.mode(), this::liveExecutor);

        List<DocumentReport> reports = new ArrayList<>();
        List<String> setupProblems = new ArrayList<>();
        for (SourceDocument document : discovery.documents()) {
            if (!setupProblems.isEmpty()) {
                reports.add(new DocumentReport(document.id(), Status.NOT_PROCESSED, Optional.empty(), Optional.empty(),
                        List.of(), List.of("the run stopped before this document")));
                continue;
            }
            DocumentReport report;
            try {
                report = process(extractor, document, options);
            } catch (SetupException e) {
                setupProblems.add(e.getMessage());
                report = new DocumentReport(document.id(), Status.NOT_PROCESSED, Optional.empty(), Optional.empty(),
                        List.of(), List.of(e.getMessage()));
            }
            reports.add(report);
            if (report.status() != Status.NOT_PROCESSED) {
                writeStatus(options, mode, catalog, report);
            }
        }
        for (String id : discovery.unsupported()) {
            DocumentReport report = setupProblems.isEmpty()
                    ? writeUnsupported(options, catalog, id)
                    : new DocumentReport(id, Status.NOT_PROCESSED, Optional.empty(), Optional.empty(), List.of(),
                            List.of("the run stopped before this document"));
            reports.add(report);
            if (report.status() != Status.NOT_PROCESSED) {
                writeStatus(options, mode, catalog, report);
            }
        }
        reports.sort(Comparator.comparing(DocumentReport::documentId));
        String duplicates = setupProblems.isEmpty() ? writeDuplicates(options, catalog) : null;
        return new PipelineReport(mode, reports, discovery.unsupported(), setupProblems, duplicates);
    }

    private DocumentReport process(RecordedExtractor extractor, SourceDocument document, PipelineOptions options) {
        String id = document.id();
        try {
            DocumentText text = DocumentText.fromUtf8(Files.readAllBytes(document.text()));
            Outcome outcome = extractor.extractTo(options.outDir().resolve(id + ".json"), id, text);
            return new DocumentReport(id, Status.OK, Optional.of(outcome.source()),
                    Optional.of(outcome.callId() + "/" + RecordedAttempt.fileName(outcome.attempt())), outcome.notes(), List.of());
        } catch (CharacterCodingException e) {
            return failed(id, List.of(document.text().getFileName() + " is not valid UTF-8"));
        } catch (ExtractionException e) {
            return failed(id, List.of(e.getMessage()));
        } catch (FixtureException e) {
            return failed(id, e.problems());
        } catch (IOException e) {
            return failed(id, List.of("file error: " + e));
        }
    }

    /**
     * The brief's rule for a document the pipeline cannot process: {@code unsupported_format} in {@code flags} and no
     * cases. No model was called, so {@code model} is left out. The same in every mode: there is nothing to record.
     */
    private static DocumentReport writeUnsupported(PipelineOptions options, FieldCatalog catalog, String id) {
        ExtractionOutput output = new ExtractionOutput(id, catalog.version(), null, List.of(UNSUPPORTED_FORMAT), List.of());
        try {
            Files.createDirectories(options.outDir());
            AtomicFiles.replace(options.outDir().resolve(id + ".json"), OutputJson.write(output));
        } catch (IOException e) {
            return failed(id, List.of("file error: " + e));
        }
        return new DocumentReport(id, Status.OK, Optional.empty(), Optional.empty(), List.of(UNSUPPORTED_NOTE), List.of());
    }

    /**
     * {@code out/duplicates.json}, from every output in {@code out/}, so that a run over some documents still compares
     * them with the rest. Deterministic and model-free, so replay rewrites it byte for byte. An output that cannot be
     * read is left out of the comparison and named in the summary.
     */
    private String writeDuplicates(PipelineOptions options, FieldCatalog catalog) {
        Path file = options.outDir().resolve(DuplicateDetector.FILE);
        try {
            List<String> missing = DuplicateDetector.missingSections(catalog, duplicateRules);
            if (!missing.isEmpty()) {
                Files.deleteIfExists(file);
                return "not written: the catalog has no section " + String.join(", ", missing);
            }
            List<ExtractionOutput> outputs = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            if (Files.isDirectory(options.outDir())) {
                try (Stream<Path> files = Files.list(options.outDir())) {
                    for (Path f : files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList()) {
                        if (f.getFileName().toString().equals(DuplicateDetector.FILE)) continue;
                        Optional<ExtractionOutput> output = readOutput(f);
                        if (output.isPresent()) outputs.add(output.get());
                        else skipped.add(f.getFileName().toString());
                    }
                }
            }
            if (outputs.isEmpty()) {
                Files.deleteIfExists(file);
                return "not written: there are no outputs to compare"
                        + (skipped.isEmpty() ? "" : "; unreadable: " + String.join(", ", skipped));
            }
            List<Group> groups = DuplicateDetector.detect(catalog, duplicateRules, outputs);
            Files.createDirectories(options.outDir());
            AtomicFiles.replace(file, DuplicateDetector.toJson(groups));
            return groups.size() + (groups.size() == 1 ? " group" : " groups") + " among " + outputs.size()
                    + " outputs, written to out/" + DuplicateDetector.FILE
                    + (skipped.isEmpty() ? "" : "; not compared, unreadable: " + String.join(", ", skipped));
        } catch (IOException e) {
            return "not written: " + e.getMessage();
        }
    }

    private static Optional<ExtractionOutput> readOutput(Path file) {
        try {
            com.fasterxml.jackson.databind.JsonNode tree = OutputJson.readTree(Files.readAllBytes(file));
            return OutputSchemaValidator.validate(tree).isEmpty() ? OutputJson.bind(tree) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static DocumentReport failed(String id, List<String> problems) {
        return new DocumentReport(id, Status.FAILED, Optional.empty(), Optional.empty(), List.of(), problems);
    }

    /** The run's one live executor, around the recorder: configured provider, limits and retries. */
    private ModelCallExecutor liveExecutor(AttemptListener recorder) {
        LlmProvider provider;
        try {
            provider = providers.create();
        } catch (IllegalStateException e) {
            throw new SetupException("cannot call the model: " + e.getMessage(), e);
        }
        return llmFactory.createExecutor(provider, recorder, clock, sleeper);
    }

    /**
     * {@code out-meta/<id>.json}: how the document's current output came about, or why this run produced none.
     * Deterministic (no times), so a replay rewrites it byte for byte. Kept out of {@code out/}, which holds only
     * the outputs.
     */
    private static void writeStatus(PipelineOptions options, String mode, FieldCatalog catalog, DocumentReport report) {
        ObjectNode root = StableJson.object();
        root.put("format", "case-intake-document-status/1");
        root.put("document_id", report.documentId());
        root.put("status", report.status().name().toLowerCase(Locale.ROOT).replace('_', '-'));
        root.put("output_written", report.status() == Status.OK);
        root.put("mode", mode);
        root.put("source", report.source().map(s -> s.name().toLowerCase(Locale.ROOT)).orElse(null));
        root.put("fixture", report.fixture().orElse(null));
        root.put("catalog_version", catalog.version());
        report.notes().forEach(root.withArray("notes")::add);
        root.withArray("notes");
        report.problems().forEach(root.withArray("problems")::add);
        root.withArray("problems");
        Path file = options.outMetaDir().resolve(report.documentId() + ".json");
        try {
            AtomicFiles.replace(file, StableJson.write(root));
        } catch (IOException e) {
            // The output itself is already in place; a missing status file must not turn success into failure.
            System.err.println("warning: cannot write " + file + ": " + e.getMessage());
        }
    }
}
