package com.caseintake.fixture;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.extraction.DocumentExtractor;
import com.caseintake.extraction.ExtractionPrompt;
import com.caseintake.llm.ModelRequest;
import com.caseintake.provenance.DocumentText;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.UncheckedIOException;

/**
 * What a recording was made for. The document hash and the contract version decide whether a recording may be
 * reused; the catalog and prompt fingerprints are diagnostics only, because replay rechecks every recorded value
 * against the current catalog anyway. No timestamps: the same call always has the same context.
 *
 * @param documentSha256  SHA-256 of the document text in UTF-8 (the document file's bytes)
 * @param contractVersion the response contract the request asked for, {@link ExtractionPrompt#CONTRACT_VERSION}
 * @param promptSha256    SHA-256 of the system instruction
 * @param schemaSha256    SHA-256 of the response schema as sent
 */
public record CallContext(String callId, String documentId, String documentSha256, String contractVersion,
                          String catalogVersion, String catalogSha256, String promptSha256, String schemaSha256) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** The context of extracting {@code document} with the current catalog and prompt. */
    public static CallContext ofExtraction(String documentId, DocumentText document, FieldCatalog catalog,
                                           String catalogSha256, ModelRequest request) {
        try {
            return new CallContext(DocumentExtractor.callId(documentId), documentId, Sha256.of(document.text()),
                    ExtractionPrompt.CONTRACT_VERSION, catalog.version(), catalogSha256,
                    Sha256.of(request.systemInstruction()), Sha256.of(JSON.writeValueAsBytes(request.responseSchema())));
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }
}
