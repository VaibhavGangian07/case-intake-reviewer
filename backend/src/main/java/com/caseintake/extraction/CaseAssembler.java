package com.caseintake.extraction;

import com.caseintake.catalog.FieldCatalog;
import com.caseintake.catalog.FieldDefinition;
import com.caseintake.catalog.ValueValidator;
import com.caseintake.extraction.CandidateDecision.CriterionCheck;
import com.caseintake.extraction.ModelExtraction.Candidate;
import com.caseintake.extraction.ModelExtraction.CriterionClaim;
import com.caseintake.extraction.ModelExtraction.FieldClaim;
import com.caseintake.output.Confidence;
import com.caseintake.output.ExtractionOutput;
import com.caseintake.output.FieldResult;
import com.caseintake.output.FieldStatus;
import com.caseintake.output.OutputCase;
import com.caseintake.output.Provenance;
import com.caseintake.provenance.DocumentText;
import com.caseintake.provenance.Evidence;
import com.caseintake.provenance.QuoteLocator;
import com.caseintake.provenance.TextSpan;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Turns the model's untrusted answer into the output, deciding everything in Java. The model proposes; this
 * class verifies against the document and the catalog.
 *
 * <p><b>Eligibility.</b> A candidate is a case only if every one of the four minimum criteria is met: the model
 * says {@code present} and at least one of its quotes for it is found in the document. A rejected candidate leaves
 * a flag saying which criteria failed. If no case remains and no candidate had a verified adverse event, the
 * document is flagged {@code no_adverse_event}. Two or more cases are flagged {@code multiple_patients}.
 *
 * <p><b>Fields.</b> Every catalog field appears in every case, in catalog order:
 * <ul>
 *   <li>{@code extracted} only if the model gave a value, a valid confidence and quotes, the value passes the
 *       catalog ({@link ValueValidator}, then written in canonical form), and every quote is found in the
 *       document ({@link Evidence#isFullyGrounded()}). The spans are the document's own text.</li>
 *   <li>{@code conflict} if the model said so and listed the candidates in its note; located quotes become its
 *       provenance.</li>
 *   <li>{@code unknown} otherwise, with a note that says why: the model said unknown, gave nothing for the field
 *       (as for a field newly added to the catalog), or gave something Java could not verify.</li>
 * </ul>
 * The quotes of a candidate are located nearest that candidate's identity quote, when it occurs exactly once.
 */
public final class CaseAssembler {

    static final String NO_ADVERSE_EVENT = "no_adverse_event";
    static final String MULTIPLE_PATIENTS = "multiple_patients";

    private final FieldCatalog catalog;
    private final QuoteLocator locator;

    public CaseAssembler(FieldCatalog catalog, DocumentText document) {
        this.catalog = catalog;
        this.locator = new QuoteLocator(document);
    }

    /** The output for one document and the decision on every candidate. */
    public record Assembly(ExtractionOutput output, List<CandidateDecision> decisions) {
        public Assembly {
            decisions = List.copyOf(decisions);
        }
    }

    public Assembly assemble(String documentId, String model, ModelExtraction extraction) {
        List<OutputCase> cases = new ArrayList<>();
        List<CandidateDecision> decisions = new ArrayList<>();
        List<String> flags = new ArrayList<>();
        for (int i = 0; i < extraction.candidates().size(); i++) {
            Candidate candidate = extraction.candidates().get(i);
            Optional<TextSpan> anchor = locator.identityAnchor(candidate.identityQuote());
            List<CriterionCheck> checks = new ArrayList<>();
            for (Criterion c : Criterion.values()) {
                checks.add(check(c, candidate.criteria().get(c), anchor));
            }
            String label = label(candidate, i);
            boolean isCase = checks.stream().allMatch(CriterionCheck::met);
            int caseIndex = -1;
            if (isCase) {
                caseIndex = cases.size();
                cases.add(new OutputCase(caseIndex, label, fields(candidate, anchor)));
            }
            CandidateDecision decision = new CandidateDecision(i, label, caseIndex, checks);
            decisions.add(decision);
            if (!isCase) {
                flags.add(label + " is not a case: " + decision.failed().stream()
                        .map(f -> f.criterion().jsonName() + " " + f.explanation()).collect(Collectors.joining("; ")));
            }
        }
        boolean anyVerifiedEvent = decisions.stream().flatMap(d -> d.checks().stream())
                .anyMatch(c -> c.criterion() == Criterion.ADVERSE_EVENT && c.met());
        if (cases.isEmpty() && !anyVerifiedEvent) {
            flags.add(0, NO_ADVERSE_EVENT);
        }
        if (cases.size() > 1) {
            flags.add(0, MULTIPLE_PATIENTS);
        }
        return new Assembly(new ExtractionOutput(documentId, catalog.version(), model, flags, cases), decisions);
    }

    private CriterionCheck check(Criterion criterion, CriterionClaim claim, Optional<TextSpan> anchor) {
        if (claim.status() != CriterionStatus.PRESENT) {
            return new CriterionCheck(criterion, claim.status(), false, "is " + claim.status().jsonName() + " according to the model");
        }
        Evidence evidence = locator.locateAll(claim.quotes(), anchor);
        if (!evidence.hasAnyLocated()) {
            return new CriterionCheck(criterion, claim.status(), false, "has no supporting quote found in the document");
        }
        return new CriterionCheck(criterion, claim.status(), true, "");
    }

    private Map<String, FieldResult> fields(Candidate candidate, Optional<TextSpan> anchor) {
        Map<String, FieldResult> fields = new LinkedHashMap<>();
        for (FieldDefinition field : catalog.fields()) {
            // The response schema requires every catalog field, so a field is missing only when the catalog gained
            // it after the response was recorded (replay under a changed catalog).
            FieldClaim claim = candidate.fields().get(field.id());
            fields.put(field.id(), claim == null
                    ? FieldResult.unknown("The recorded response does not contain this field. It may have been added to the catalog after the response was recorded.")
                    : field(field, claim, anchor));
        }
        return fields;
    }

    private FieldResult field(FieldDefinition field, FieldClaim claim, Optional<TextSpan> anchor) {
        if (claim.problem().isPresent()) {
            return unverified(claim.problem().get());
        }
        if (FieldStatus.UNKNOWN.jsonName().equals(claim.status())) {
            return FieldResult.unknown(blankToNull(claim.note()));
        }
        if (FieldStatus.CONFLICT.jsonName().equals(claim.status())) {
            return conflict(claim, anchor);
        }
        if (!FieldStatus.EXTRACTED.jsonName().equals(claim.status())) {
            return unverified("the model's status '" + claim.status() + "' is not one of "
                    + String.join(", ", catalog.statuses().keySet()));
        }
        return extracted(field, claim, anchor);
    }

    private FieldResult extracted(FieldDefinition field, FieldClaim claim, Optional<TextSpan> anchor) {
        if (claim.value() == null) {
            return unverified("the model marked it extracted but gave no value");
        }
        // Null-checked first: the catalog's immutable list throws on contains(null).
        Optional<Confidence> confidence = claim.confidence() != null && catalog.confidenceLevels().contains(claim.confidence())
                ? Confidence.fromJsonName(claim.confidence()) : Optional.empty();
        if (confidence.isEmpty()) {
            return unverified("the model gave no valid confidence (" + String.join(", ", catalog.confidenceLevels()) + ")");
        }
        Optional<String> invalid = ValueValidator.validate(field, claim.value());
        if (invalid.isPresent()) {
            return unverified("the model's value " + claim.value() + " fails the catalog: " + invalid.get());
        }
        JsonNode value = ValueValidator.normalize(field, claim.value());
        Evidence evidence = locator.locateAll(claim.quotes(), anchor);
        if (!evidence.isFullyGrounded()) {
            // Evidence words its own problem: "no supporting quote was given" or "Unverified evidence: ...".
            String problem = evidence.problem().orElseThrow();
            return FieldResult.unknown(Character.toUpperCase(problem.charAt(0)) + problem.substring(1) + ".");
        }
        return FieldResult.extractedFromSpans(value, confidence.get(), evidence.spans(), blankToNull(claim.note()));
    }

    private FieldResult conflict(FieldClaim claim, Optional<TextSpan> anchor) {
        String note = blankToNull(claim.note());
        if (note == null) {
            return unverified("the model reported a conflict but listed no candidate values");
        }
        List<Provenance> provenance = locator.locateAll(claim.quotes(), anchor).spans().stream().map(Provenance::of).toList();
        return FieldResult.conflict(note, provenance);
    }

    /** Unknown, with the reason Java did not accept the model's answer. */
    private static FieldResult unverified(String reason) {
        return FieldResult.unknown("Not verified: " + reason + ".");
    }

    private static String label(Candidate candidate, int index) {
        String label = blankToNull(candidate.label());
        return label != null ? label.strip() : "Candidate " + (index + 1);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
