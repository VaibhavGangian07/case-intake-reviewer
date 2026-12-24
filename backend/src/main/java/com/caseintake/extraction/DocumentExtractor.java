package com.caseintake.extraction;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.extraction.CaseAssembler.Assembly;
import com.caseintake.extraction.ExtractionException.Stage;
import com.caseintake.llm.LlmProvider;
import com.caseintake.llm.ModelCallException;
import com.caseintake.llm.ModelRequest;
import com.caseintake.llm.ModelResponse;
import com.caseintake.output.OutputValidator;
import com.caseintake.output.OutputViolation;
import com.caseintake.provenance.DocumentText;

import java.util.List;

/**
 * Extracts one document: build the request, make the one model call, parse the answer, let Java decide the
 * cases and fields, and validate the result against the output contract. It writes nothing; the caller decides
 * where the output and the exchange go.
 *
 * <p>{@link #process} is the same work without the call, for an answer obtained another way (a recording).
 */
public final class DocumentExtractor {

    private final FieldCatalog catalog;
    private final LlmProvider provider;

    public DocumentExtractor(FieldCatalog catalog, LlmProvider provider) {
        this.catalog = catalog;
        this.provider = provider;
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
        ModelResponse response;
        try {
            response = provider.complete(request);
        } catch (ModelCallException e) {
            throw new ExtractionException(Stage.MODEL_CALL, documentId, List.of(e.getMessage()), e);
        }
        return process(documentId, document, request, response);
    }

    public ExtractionResult process(String documentId, DocumentText document, ModelRequest request,
                                    ModelResponse response) throws ExtractionException {
        ModelExtraction extraction;
        try {
            extraction = ModelExtractionParser.parse(response.text());
        } catch (UnusableResponseException e) {
            throw new ExtractionException(Stage.UNUSABLE_RESPONSE, documentId, e.problems(), e);
        }
        Assembly assembly = new CaseAssembler(catalog, document).assemble(documentId, response.qualifiedModel(), extraction);
        List<OutputViolation> violations = OutputValidator.validate(assembly.output(), catalog, document);
        if (!violations.isEmpty()) {
            throw new ExtractionException(Stage.OUTPUT_INVALID, documentId,
                    violations.stream().map(OutputViolation::toString).toList(), null);
        }
        return new ExtractionResult(request, response, extraction, assembly);
    }
}
