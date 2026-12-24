package com.caseintake.extraction;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The model's answer, parsed but not yet trusted: nothing here has been checked against the document or the
 * catalog. {@link CaseAssembler} decides what of it becomes output.
 */
public record ModelExtraction(Assessment assessment, List<Candidate> candidates) {

    public ModelExtraction {
        candidates = List.copyOf(candidates);
    }

    /** The model's view of the document as a whole. */
    public record Assessment(boolean readable, String note) {
    }

    /** One person the model thinks may be a patient. */
    public record Candidate(String label, String identityQuote, Map<Criterion, CriterionClaim> criteria,
                            Map<String, FieldClaim> fields) {
        public Candidate {
            criteria = Collections.unmodifiableMap(new EnumMap<>(criteria));
            fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        }
    }

    /** The model's verdict on one minimum criterion and the quotes it gives for it. */
    public record CriterionClaim(CriterionStatus status, List<String> quotes, String reason) {
        public CriterionClaim {
            quotes = List.copyOf(quotes);
        }
    }

    /**
     * The model's answer for one catalog field, as given. Status and confidence are kept as text because the
     * catalog, not this class, defines what is allowed.
     *
     * @param problem set when the field's JSON was not the shape the schema asked for; the other components are
     *                then empty
     */
    public record FieldClaim(String status, JsonNode value, String confidence, List<String> quotes, String note,
                             Optional<String> problem) {
        public FieldClaim {
            quotes = List.copyOf(quotes);
        }

        static FieldClaim malformed(String problem) {
            return new FieldClaim(null, null, null, List.of(), null, Optional.of(problem));
        }
    }
}
