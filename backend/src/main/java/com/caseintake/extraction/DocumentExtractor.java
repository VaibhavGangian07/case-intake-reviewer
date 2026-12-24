package com.caseintake.extraction;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.extraction.CaseAssembler.Assembly;
import com.caseintake.extraction.ExtractionException.Stage;
import com.caseintake.llm.LlmProvider;
import com.caseintake.llm.ModelCallException;
import com.caseintake.llm.ModelCallException.Kind;
import com.caseintake.llm.ModelCallExecutor;
import com.caseintake.llm.ModelRequest;
import com.caseintake.llm.ModelResponse;
import com.caseintake.llm.ResponseRejectedException;
import com.caseintake.output.OutputValidator;
import com.caseintake.output.OutputViolation;
import com.caseintake.provenance.DocumentText;

import java.util.List;

/**
 * Extracts one document: build the request, call the model through the {@link ModelCallExecutor} (which applies
 * the rate limit, the token budget and bounded retries), parse the answer, let Java decide the cases and fields,
 * and validate the result against the output contract. It writes nothing; the caller decides where the output and
 * the exchange go.
 *
 * <p>The parser is the executor's response handler: an answer that is not the schema's JSON is rejected as a whole
 * and may be retried. A problem inside one field is not: it becomes an {@code unknown} field, never a new call.
 *
 * <p>{@link #process} is the same work without the call, for an answer obtained another way (a recording).
 */
public final class DocumentExtractor {

    private final FieldCatalog catalog;
    private final ModelCallExecutor executor;

    public DocumentExtractor(FieldCatalog catalog, ModelCallExecutor executor) {
        this.catalog = catalog;
        this.executor = executor;
    }

    /** One attempt per document, no limits: the provider as it is. */
    public DocumentExtractor(FieldCatalog catalog, LlmProvider provider) {
        this(catalog, ModelCallExecutor.singleAttempt(provider));
    }

    /** The logical call id of a document's extraction: the same for all its attempts. */
    public static String callId(String documentId) {
        return documentId + "/extract";
    }

    /** Everything about one extraction: the exchange, the parsed answer and Java's decisions. */
    public record ExtractionResult(ModelRequest request, ModelResponse response, ModelExtraction extraction,
                                   Assembly assembly) {
    }

    public ModelRequest request(String documentId, DocumentText document) {
        return ExtractionPrompt.request(catalog, documentId, document);
    }

    public ExtractionResult extract(String documentId, DocumentText document) throws ExtractionException {
        ModelRequest request = request(documentId, document);
        Parsed parsed;
        try {
            parsed = executor.execute(callId(documentId), request, DocumentExtractor::parse);
        } catch (ModelCallException e) {
            Stage stage = e.kind() == Kind.UNUSABLE_RESPONSE ? Stage.UNUSABLE_RESPONSE : Stage.MODEL_CALL;
            throw new ExtractionException(stage, documentId, List.of(e.getMessage()), e);
        }
        return assemble(documentId, document, request, parsed.response(), parsed.extraction());
    }

    public ExtractionResult process(String documentId, DocumentText document, ModelRequest request,
                                    ModelResponse response) throws ExtractionException {
        ModelExtraction extraction;
        try {
            extraction = ModelExtractionParser.parse(response.text());
        } catch (UnusableResponseException e) {
            throw new ExtractionException(Stage.UNUSABLE_RESPONSE, documentId, e.problems(), e);
        }
        return assemble(documentId, document, request, response, extraction);
    }

    private ExtractionResult assemble(String documentId, DocumentText document, ModelRequest request,
                                      ModelResponse response, ModelExtraction extraction) throws ExtractionException {
        Assembly assembly = new CaseAssembler(catalog, document).assemble(documentId, response.qualifiedModel(), extraction);
        List<OutputViolation> violations = OutputValidator.validate(assembly.output(), catalog, document);
        if (!violations.isEmpty()) {
            throw new ExtractionException(Stage.OUTPUT_INVALID, documentId,
                    violations.stream().map(OutputViolation::toString).toList(), null);
        }
        return new ExtractionResult(request, response, extraction, assembly);
    }

    private record Parsed(ModelResponse response, ModelExtraction extraction) {
    }

    private static Parsed parse(ModelResponse response) throws ResponseRejectedException {
        try {
            return new Parsed(response, ModelExtractionParser.parse(response.text()));
        } catch (UnusableResponseException e) {
            throw new ResponseRejectedException(e.problems(), e);
        }
    }
}
