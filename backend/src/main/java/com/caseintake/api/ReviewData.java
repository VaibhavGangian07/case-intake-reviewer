package com.caseintake.api;

import com.caseintake.api.ReviewViews.DocumentDetail;
import com.caseintake.api.ReviewViews.DocumentSummary;
import com.caseintake.api.ReviewViews.Health;
import com.caseintake.api.ReviewViews.OutputStatus;
import com.caseintake.api.ReviewViews.Problem;
import com.caseintake.api.ReviewViews.Recording;
import com.caseintake.api.ReviewViews.RunStatus;
import com.caseintake.catalog.CatalogException;
import com.caseintake.catalog.CatalogLoader;
import com.caseintake.catalog.FieldCatalog;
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
import com.caseintake.provenance.DocumentText;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Everything the API serves, read from the repository layout the pipeline writes: {@code documents/}, the catalog,
 * {@code out/}, {@code out-meta/} and {@code fixtures/}. Read-only: every request reads the files again and nothing is
 * ever written, cached or sent to a model. The output is served as committed; this class only judges it, with the
 * pipeline's own checks ({@link OutputValidator}, {@link FixtureCompatibility}), and reports what it finds beside it.
 *
 * <p>Which documents: every core document ({@code documents/*.txt}), and a stretch document once the pipeline has
 * written an output or a status file for it. A document without a text version has nothing to show and is left out.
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
    /** The data root as absolute path prefixes, with either separator, longest first. */
    private final List<String> localRoots;

    /**
     * @param root        the repository root (holds documents/, out/, out-meta/, fixtures/)
     * @param catalogPath the catalog file; relative paths are resolved against {@code root}
     */
    public ReviewData(Path root, Path catalogPath) {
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

    private record Source(SourceDocument document, DocumentText text) {
    }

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
        for (SourceDocument d : documents()) {
            Source source = read(d);
            OutputCheck output = output(source, catalog);
            RunStatus run = run(d.id());
            Recording recording = recording(source, catalog);
            JsonNode out = output.output();
            summaries.add(new DocumentSummary(d.id(), title(source.text().text()), d.stretch(),
                    out == null ? null : out.get("cases").size(),
                    out == null ? null : strings(out.get("flags")),
                    output.status(), run.status(), recording.usable(), !recording.drift().isEmpty()));
        }
        return summaries;
    }

    public DocumentDetail document(String id) {
        Catalog catalog = catalog();
        SourceDocument d = documents().stream().filter(s -> s.id().equals(id)).findFirst()
                .orElseThrow(() -> new NotFoundException(id));
        Source source = read(d);
        OutputCheck output = output(source, catalog);
        return new DocumentDetail(d.id(), title(source.text().text()), d.stretch(), source.text().text(),
                output.output(), output.status(), output.problems(), run(d.id()), recording(source, catalog));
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

    private List<SourceDocument> documents() {
        try {
            return DocumentDiscovery.discover(root.resolve("documents"), true, List.of()).documents().stream()
                    .filter(d -> !d.stretch() || Files.exists(outFile(d.id())) || Files.exists(metaFile(d.id())))
                    .toList();
        } catch (IOException | DiscoveryException e) {
            // The cause names absolute paths; the response does not.
            throw new UnavailableException("the documents folder is missing or cannot be listed", e);
        }
    }

    private Source read(SourceDocument d) {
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
                OutputValidator.validate(tree, catalog.catalog(), source.text())));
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

    private Recording recording(Source source, Catalog catalog) {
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
