package com.caseintake.provenance;

/** The outcome of locating one quote: either where it is, or why it could not be placed. */
public sealed interface QuoteLocation {

    /** The quote as the model wrote it. */
    String quote();

    /**
     * @param span        the chosen occurrence
     * @param kind        whether the quote matched character for character, or only after normalization
     * @param occurrences how many places matched at that level; above 1, the identity anchor or position decided
     */
    record Located(String quote, TextSpan span, MatchKind kind, int occurrences) implements QuoteLocation {
    }

    record NotLocated(String quote, Reason reason) implements QuoteLocation {
    }

    enum MatchKind {
        /** The quote occurs in the document exactly as written. */
        EXACT,
        /** The quote occurs once whitespace, case, dashes, quotation marks and trailing dots are normalized. */
        NORMALIZED
    }

    enum Reason {
        /** No quote text at all. */
        EMPTY("the quote is empty"),
        /** Under 3 characters after normalization: the checker refuses such provenance. */
        TOO_SHORT("the quote is shorter than 3 characters"),
        /** Neither an exact nor a normalized match exists. No fuzzy matching is attempted. */
        NOT_FOUND("the quote does not occur in the document");

        private final String description;

        Reason(String description) {
            this.description = description;
        }

        public String description() {
            return description;
        }
    }
}
