package com.caseintake.api;

import com.caseintake.api.ReviewViews.CasePair;
import com.caseintake.api.ReviewViews.CaseSide;
import com.caseintake.api.ReviewViews.DocumentDetail;
import com.caseintake.api.ReviewViews.DuplicateGroup;
import com.caseintake.api.ReviewViews.Duplicates;
import com.caseintake.api.ReviewViews.FieldPair;
import com.caseintake.api.ReviewViews.DocumentSummary;
import com.caseintake.api.ReviewViews.Health;
import com.caseintake.api.ReviewViews.OutputStatus;
import com.caseintake.api.ReviewViews.Problem;
import com.caseintake.api.ReviewViews.Recording;
import com.caseintake.api.ReviewViews.RunStatus;
import com.caseintake.catalog.CatalogException;
import com.caseintake.catalog.CatalogLoader;
import com.caseintake.catalog.FieldCatalog;
import com.caseintake.duplicates.CaseComparison;
import com.caseintake.duplicates.CaseComparison.FieldComparison;
import com.caseintake.duplicates.DuplicateDetector;
import com.caseintake.duplicates.DuplicateDetector.Match;
import com.caseintake.duplicates.DuplicateRules;
import com.caseintake.output.ExtractionOutput;
import com.caseintake.output.OutputCase;
import com.caseintake.extraction.DocumentExtractor;
import com.caseintake.extraction.ExtractionPrompt;
import com.caseintake.fixture.CallContext;
import com.caseintake.fixture.FixtureCompatibility;
import com.caseintake.fixture.FixtureStore;
import com.caseintake.fixture.Sha256;
import com.caseintake.output.OutputJson;
import com.caseintake.output.OutputSchemaValidator;
import com.caseintake.output.OutputValidator;
import com.caseintake.output.OutputViolation;
import com.caseintake.pipeline.DocumentDiscovery;
import com.caseintake.pipeline.DocumentDiscovery.DiscoveryException;
import com.caseintake.pipeline.DocumentDiscovery.SourceDocument;
import com.caseintake.pipeline.PipelineService;
import com.caseintake.provenance.DocumentText;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Everything the API serves, read from the repository layout the pipeline writes: {@code documents/}, the catalog,
 * {@code out/}, {@code out-meta/} and {@code fixtures/}. Read-only: every request reads the files again and nothing is
 * ever written, cached or sent to a model. The output is served as committed; this class only judges it, with the
 * pipeline's own checks ({@link OutputValidator}, {@link FixtureCompatibility}), and reports what it finds beside it.
 *
 * <p>Which documents: every core document, and a stretch document once the pipeline has written an output or a status
 * file for it. A document without a text version (S03 exists only as a PDF) is listed with {@code text_available}
 * false and the name of the file it exists as: it has no text to serve, its file is never read, and its output must
 * be flagged {@code unsupported_format} with no cases, as the pipeline writes it.
 */
public final class ReviewData {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String STATUS_FORMAT = "case-intake-document-status/1";
    private static final Pattern SUBJECT = Pattern.compile("(?im)^\\s*subject:\\s*(\\S.*?)\\s*$");
    /** A Subject header counts only near the top, where an email's headers are. */
    private static final int HEADER_LINES = 12;
    /** How the fixture store words a read failure; what follows it is the exception's text. */
    private static final String CANNOT_BE_READ = " cannot be read";

    private final Path root;
    private final Path catalogPath;
    private final DuplicateRules duplicateRules;
    /** The data root as absolute path prefixes, with either separator, longest first. */
    private final List<String> localRoots;

    /**
     * @param root        the repository root (holds documents/, out/, out-meta/, fixtures/)
     * @param catalogPath the catalog file; relative paths are resolved against {@code root}
     */
    public ReviewData(Path root, Path catalogPath) {
        this(root, catalogPath, DuplicateRules.DEFAULT);
    }

    /** @param duplicateRules the sections a duplicate must agree on, as the pipeline used them */
    public ReviewData(Path root, Path catalogPath, DuplicateRules duplicateRules) {
        this.duplicateRules = duplicateRules;
        this.root = root;
        this.catalogPath = root.resolve(catalogPath);
        String absolute = root.toAbsolutePath().normalize().toString();
        String slashed = absolute.replace('\\', '/');
        this.localRoots = List.of(absolute + "\\", slashed + "/", absolute, slashed);
    }

    /** The data is missing or broken as a whole: the catalog or the documents folder. Maps to 503. */
    public static final class UnavailableException extends RuntimeException {
        UnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** No such document. Maps to 404. */
    public static final class NotFoundException extends RuntimeException {
        NotFoundException(String id) {
            super("no document '" + id + "'");
        }
    }

    private record Catalog(FieldCatalog catalog, JsonNode json, String sha256) {
    }

    /** A listed document: with its text file, or, without one, the name of the file it exists as. */
    private record Listed(String id, boolean stretch, Path text, String sourceFile) {
        boolean hasText() {
            return text != null;
        }
    }

    /** {@code text} is null for a document without a text version. */
    private record Source(Listed document, DocumentText text) {
        String title() {
            return text == null ? document.sourceFile() : ReviewData.title(text.text());
        }
    }

    /** Stands in for the text when checking the output of a document without one: any quote fails against it. */
    private static final DocumentText NO_TEXT = DocumentText.of("");

    private record OutputCheck(OutputStatus status, JsonNode output, List<Problem> problems) {
    }

    public Health health() {
        Catalog catalog = catalog();
        return new Health("ok", catalog.catalog().version(), documents().size());
    }

    /** The catalog file as it is, for the UI to render from. */
    public JsonNode catalogJson() {
        return catalog().json();
    }

    public List<DocumentSummary> list() {
        Catalog catalog = catalog();
        List<DocumentSummary> summaries = new ArrayList<>();
        for (Listed d : documents()) {
            Source source = read(d);
            OutputCheck output = output(source, catalog);
            RunStatus run = run(d.id());
            Recording recording = recording(source, catalog);
            JsonNode out = output.output();
            summaries.add(new DocumentSummary(d.id(), source.title(), d.stretch(), d.hasText(), d.sourceFile(),
                    out == null ? null : out.get("cases").size(),
                    out == null ? null : strings(out.get("flags")),
                    output.status(), run.status(), recording != null && recording.usable(),
                    recording != null && !recording.drift().isEmpty()));
        }
        return summaries;
    }

    public DocumentDetail document(String id) {
        Catalog catalog = catalog();
        Listed d = documents().stream().filter(s -> s.id().equals(id)).findFirst()
                .orElseThrow(() -> new NotFoundException(id));
        Source source = read(d);
        OutputCheck output = output(source, catalog);
        return new DocumentDetail(d.id(), source.title(), d.stretch(), d.hasText(), d.sourceFile(),
                source.text() == null ? null : source.text().text(),
                output.output(), output.status(), output.problems(), run(d.id()), recording(source, catalog));
    }

    /**
     * {@code out/duplicates.json} as the pipeline wrote it, and for each group how its documents' cases compare by
     * the current outputs, so the UI can show them side by side. Read-only, like the rest.
     */
    public Duplicates duplicates() {
        Catalog catalog = catalog();
        Path file = root.resolve("out").resolve(DuplicateDetector.FILE);
        if (!Files.exists(file)) {
            return new Duplicates("missing", List.of(), List.of());
        }
        JsonNode tree;
        try {
            tree = JSON.readTree(Files.readAllBytes(file));
        } catch (IOException e) {
            return new Duplicates("malformed", List.of("not valid JSON"), List.of());
        }
        List<String> shape = DuplicateDetector.problems(tree);
        if (!shape.isEmpty()) {
            return new Duplicates("malformed", shape, List.of());
        }
        List<String> problems = new ArrayList<>();
        List<DuplicateGroup> groups = new ArrayList<>();
        for (JsonNode g : tree.get("groups")) {
            List<String> ids = strings(g.get("document_ids"));
            List<CasePair> pairs = new ArrayList<>();
            for (int i = 0; i < ids.size(); i++) {
                for (int j = i + 1; j < ids.size(); j++) {
                    String first = ids.get(i);
                    String second = ids.get(j);
                    Optional<ExtractionOutput> a = readableOutput(first, catalog, problems);
                    Optional<ExtractionOutput> b = readableOutput(second, catalog, problems);
                    if (a.isPresent() && b.isPresent()) {
                        bestPair(catalog.catalog(), a.get(), b.get()).ifPresentOrElse(pairs::add, () -> problems.add(
                                first + " and " + second + " are grouped, but one of them has no case"));
                    }
                }
            }
            groups.add(new DuplicateGroup(ids, g.path("confidence").asText(null), g.path("reason").asText(null), pairs));
        }
        return new Duplicates("valid", problems, groups);
    }

    /** A listed document's output, when it can be compared; otherwise why not, in {@code problems}. */
    private Optional<ExtractionOutput> readableOutput(String id, Catalog catalog, List<String> problems) {
        Optional<Listed> d = documents().stream().filter(s -> s.id().equals(id)).findFirst();
        if (d.isEmpty()) {
            problems.add("no document '" + id + "'");
            return Optional.empty();
        }
        OutputCheck check = output(read(d.get()), catalog);
        Optional<ExtractionOutput> bound = check.output() == null ? Optional.empty() : OutputJson.bind(check.output());
        if (bound.isEmpty()) {
            problems.add(id + ": the output is " + check.status().name().toLowerCase(Locale.ROOT));
        }
        return bound;
    }

    /** The two cases that match by the rules, at the best confidence; else the pair that agrees most. */
    private Optional<CasePair> bestPair(FieldCatalog catalog, ExtractionOutput a, ExtractionOutput b) {
        CasePair best = null;
        int bestScore = -1;
        for (OutputCase ca : a.cases()) {
            for (OutputCase cb : b.cases()) {
                Optional<Match> match = DuplicateDetector.match(catalog, duplicateRules, a, ca, b, cb);
                List<FieldComparison> fields = match.map(Match::fields).orElseGet(() -> CaseComparison.compare(catalog, ca, cb));
                int agreeing = (int) fields.stream().filter(c -> c.agreement().agrees()).count();
                int score = match.map(m -> m.confidence() == DuplicateDetector.Confidence.HIGH ? 2000 : 1000).orElse(0) + agreeing;
                if (score > bestScore) {
                    bestScore = score;
                    best = new CasePair(side(a, ca), side(b, cb), match.isPresent(),
                            match.map(m -> m.confidence().jsonName()).orElse(null),
                            fields.stream().map(c -> new FieldPair(c.field().id(),
                                    c.agreement().name().toLowerCase(Locale.ROOT), c.shared())).toList());
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private CaseSide side(ExtractionOutput output, OutputCase kase) {
        String title = documents().stream().filter(s -> s.id().equals(output.documentId())).findFirst()
                .map(d -> read(d).title()).orElse(output.documentId());
        return new CaseSide(output.documentId(), title, kase.caseIndex(), kase.label());
    }

    /** The first Subject header near the top, else the first non-blank line. */
    static String title(String text) {
        String head = String.join("\n", text.lines().limit(HEADER_LINES).toList());
        Matcher subject = SUBJECT.matcher(head);
        if (subject.find()) {
            return subject.group(1);
        }
        return text.lines().map(String::strip).filter(l -> !l.isEmpty()).findFirst().orElse("");
    }

    private Catalog catalog() {
        try {
            byte[] bytes = Files.readAllBytes(catalogPath);
            FieldCatalog catalog = CatalogLoader.parse(bytes, String.valueOf(catalogPath.getFileName()));
            return new Catalog(catalog, JSON.readTree(bytes), Sha256.of(bytes));
        } catch (IOException e) {
            throw new UnavailableException("the catalog cannot be read", e);
        } catch (CatalogException e) {
            throw new UnavailableException("the catalog is not valid: " + String.join("; ", e.problems()), e);
        }
    }

    private List<Listed> documents() {
        Path documents = root.resolve("documents");
        try {
            DocumentDiscovery.Discovery found = DocumentDiscovery.discover(documents, true, List.of());
            List<Listed> all = new ArrayList<>();
            for (SourceDocument d : found.documents()) {
                all.add(new Listed(d.id(), d.stretch(), d.text(), null));
            }
            for (String id : found.unsupported()) {
                Optional<String> core = otherFormat(documents, id);
                Optional<String> stretch = core.isPresent() ? Optional.empty() : otherFormat(documents.resolve("stretch"), id);
                all.add(new Listed(id, core.isEmpty(), null, core.or(() -> stretch).orElse(id)));
            }
            return all.stream()
                    .filter(d -> !d.stretch() || Files.exists(outFile(d.id())) || Files.exists(metaFile(d.id())))
                    .sorted(Comparator.comparing(Listed::stretch).thenComparing(Listed::id))
                    .toList();
        } catch (IOException | DiscoveryException e) {
            // The cause names absolute paths; the response does not.
            throw new UnavailableException("the documents folder is missing or cannot be listed", e);
        }
    }

    /** The name of the file {@code id} exists as in {@code dir}, such as S03.pdf; never opened. */
    private static Optional<String> otherFormat(Path dir, String id) throws IOException {
        if (!Files.isDirectory(dir)) {
            return Optional.empty();
        }
        try (var files = Files.list(dir)) {
            return files.filter(Files::isRegularFile).map(f -> f.getFileName().toString())
                    .filter(n -> n.startsWith(id + ".")).sorted().findFirst();
        }
    }

    private Source read(Listed d) {
        if (!d.hasText()) {
            return new Source(d, null);
        }
        try {
            return new Source(d, DocumentText.fromUtf8(Files.readAllBytes(d.text())));
        } catch (CharacterCodingException e) {
            throw new UnavailableException("document " + d.id() + " is not UTF-8 text", e);
        } catch (IOException e) {
            throw new UnavailableException("document " + d.id() + " cannot be read", e);
        }
    }

    private OutputCheck output(Source source, Catalog catalog) {
        String id = source.document().id();
        Path file = outFile(id);
        if (!Files.exists(file)) {
            return new OutputCheck(OutputStatus.MISSING, null, List.of());
        }
        JsonNode tree;
        try {
            tree = OutputJson.readTree(Files.readAllBytes(file));
        } catch (IOException e) {
            return new OutputCheck(OutputStatus.MALFORMED, null, List.of(new Problem("", "not valid JSON")));
        }
        List<OutputViolation> shape = OutputSchemaValidator.validate(tree);
        if (!shape.isEmpty()) {
            return new OutputCheck(OutputStatus.MALFORMED, null, problems(shape));
        }
        List<Problem> problems = new ArrayList<>(problems(
                OutputValidator.validate(tree, catalog.catalog(), source.text() == null ? NO_TEXT : source.text())));
        if (source.text() == null && !strings(tree.get("flags")).contains(PipelineService.UNSUPPORTED_FORMAT)) {
            problems.add(new Problem("/flags", "the document has no text version, so the output must be flagged "
                    + PipelineService.UNSUPPORTED_FORMAT));
        }
        if (source.text() == null && !tree.get("cases").isEmpty()) {
            problems.add(new Problem("/cases", "the document has no text version, so the output must have no cases"));
        }
        if (!id.equals(tree.get("document_id").asText())) {
            problems.add(new Problem("/document_id", "is '" + tree.get("document_id").asText() + "', not '" + id + "'"));
        }
        return new OutputCheck(problems.isEmpty() ? OutputStatus.VALID : OutputStatus.INVALID, tree, problems);
    }

    private RunStatus run(String id) {
        Path file = metaFile(id);
        if (!Files.exists(file)) {
            return RunStatus.absent(RunStatus.MISSING, List.of());
        }
        JsonNode meta;
        try {
            meta = JSON.readTree(Files.readAllBytes(file));
        } catch (IOException e) {
            return RunStatus.absent(RunStatus.UNREADABLE, List.of("the status file is not valid JSON"));
        }
        String status = text(meta, "status");
        if (!meta.isObject() || !STATUS_FORMAT.equals(text(meta, "format")) || !id.equals(text(meta, "document_id"))
                || !("ok".equals(status) || "failed".equals(status))) {
            return RunStatus.absent(RunStatus.UNREADABLE,
                    List.of("not a " + STATUS_FORMAT + " status file for " + id));
        }
        JsonNode written = meta.get("output_written");
        return new RunStatus(status, written != null && written.isBoolean() ? written.asBoolean() : null,
                text(meta, "mode"), text(meta, "source"), text(meta, "fixture"), text(meta, "catalog_version"),
                served(strings(meta.get("notes"))), served(strings(meta.get("problems"))));
    }

    /** Null for a document without a text version: it is never sent to the model, so there is no recording. */
    private Recording recording(Source source, Catalog catalog) {
        if (source.text() == null) {
            return null;
        }
        String id = source.document().id();
        CallContext current = CallContext.ofExtraction(id, source.text(), catalog.catalog(), catalog.sha256(),
                ExtractionPrompt.request(catalog.catalog(), id, source.text()));
        FixtureCompatibility.Result found = FixtureCompatibility.check(new FixtureStore(root.resolve("fixtures")), current);
        String fixture = found.attempt().map(a -> DocumentExtractor.callId(id) + "/" + a.fileName()).orElse(null);
        return new Recording(fixture, found.usable(), served(found.notes()), served(found.problems()));
    }

    /**
     * Messages from the pipeline and the fixture store, as the API may serve them. Those messages are written for
     * the operator's console: a read failure ends with the exception's text, which can hold an absolute path or a
     * piece of the unreadable file. Served, a read failure stops at "cannot be read", and the data root is removed
     * from any path, leaving it relative to the repository.
     */
    private List<String> served(List<String> messages) {
        return messages.stream().map(this::served).toList();
    }

    private String served(String message) {
        int detail = message.indexOf(CANNOT_BE_READ + ":");
        String m = detail < 0 ? message : message.substring(0, detail + CANNOT_BE_READ.length());
        for (String prefix : localRoots) {
            m = m.replace(prefix, "");
        }
        return m;
    }

    private Path outFile(String id) {
        return root.resolve("out").resolve(id + ".json");
    }

    private Path metaFile(String id) {
        return root.resolve("out-meta").resolve(id + ".json");
    }

    private static List<Problem> problems(List<OutputViolation> violations) {
        return violations.stream().map(v -> new Problem(v.path(), v.message())).toList();
    }

    private static String text(JsonNode node, String name) {
        return Optional.ofNullable(node.get(name)).filter(JsonNode::isTextual).map(JsonNode::asText).orElse(null);
    }

    private static List<String> strings(JsonNode array) {
        if (array == null || !array.isArray()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.isTextual() ? n.asText() : n.toString()));
        return out;
    }
}
