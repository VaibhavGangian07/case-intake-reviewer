package com.caseintake.provenance;

import com.caseintake.provenance.QuoteLocation.Located;
import com.caseintake.provenance.QuoteLocation.MatchKind;
import com.caseintake.provenance.QuoteLocation.NotLocated;
import com.caseintake.provenance.QuoteLocation.Reason;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Finds where in one document the model's quotes are, and turns them into code-point spans of the document's own
 * text. The model returns quotes only, never offsets; this class is the only place offsets come from.
 *
 * <p>Matching, in order, with no fuzzy step:
 * <ol>
 *   <li><b>Exact:</b> the quote occurs character for character.</li>
 *   <li><b>Normalized:</b> it occurs once whitespace, case, dashes, quotation marks and trailing dots are
 *       normalized (see {@link NormalizedText}). The span then covers the document's own characters.</li>
 *   <li>Otherwise it is {@link Reason#NOT_FOUND}.</li>
 * </ol>
 * When the quote occurs more than once, the occurrence nearest the candidate's identity anchor wins (the place
 * the document identifies the patient), and without an anchor the earliest. Ties go to the earlier occurrence.
 *
 * <p>One instance per document; it precomputes the normalized text and is safe to share.
 */
public final class QuoteLocator {

    /** The checker rejects provenance whose quote normalizes to fewer characters than this. */
    static final int MIN_QUOTE_LENGTH = 3;

    private final DocumentText document;
    private final NormalizedText normalized;

    public QuoteLocator(DocumentText document) {
        this.document = document;
        this.normalized = NormalizedText.of(document.text());
    }

    public DocumentText document() {
        return document;
    }

    /** Locates a quote with no anchor: the earliest occurrence wins. */
    public QuoteLocation locate(String quote) {
        return locate(quote, Optional.empty());
    }

    /** Locates a quote, preferring the occurrence nearest the anchor when there are several. */
    public QuoteLocation locate(String quote, Optional<TextSpan> anchor) {
        if (quote == null || quote.isBlank()) {
            return new NotLocated(quote == null ? "" : quote, Reason.EMPTY);
        }
        if (!isLongEnough(quote)) {
            return new NotLocated(quote, Reason.TOO_SHORT);
        }
        String normalizedQuote = NormalizedText.ofQuote(quote);
        List<TextSpan> exact = exactOccurrences(quote);
        if (!exact.isEmpty()) {
            return new Located(quote, choose(exact, anchor), MatchKind.EXACT, exact.size());
        }
        List<TextSpan> fallback = normalizedOccurrences(normalizedQuote);
        if (!fallback.isEmpty()) {
            return new Located(quote, choose(fallback, anchor), MatchKind.NORMALIZED, fallback.size());
        }
        return new NotLocated(quote, Reason.NOT_FOUND);
    }

    /**
     * Whether a quote is long enough to serve as provenance: at least {@value #MIN_QUOTE_LENGTH} characters once
     * normalized, the checker's minimum.
     */
    public static boolean isLongEnough(String quote) {
        return quote != null && NormalizedText.ofQuote(quote).length() >= MIN_QUOTE_LENGTH;
    }

    /**
     * The span that identifies a candidate patient, used as the anchor for that candidate's other quotes. Only a
     * quote that occurs exactly once can anchor: if it occurs twice, it cannot say which place is the patient's.
     */
    public Optional<TextSpan> identityAnchor(String identityQuote) {
        return locate(identityQuote) instanceof Located located && located.occurrences() == 1
                ? Optional.of(located.span())
                : Optional.empty();
    }

    /** Locates every quote of one field or criterion against the same anchor. */
    public Evidence locateAll(List<String> quotes, Optional<TextSpan> anchor) {
        List<QuoteLocation> locations = new ArrayList<>(quotes.size());
        for (String quote : quotes) {
            locations.add(locate(quote, anchor));
        }
        return new Evidence(locations);
    }

    private List<TextSpan> exactOccurrences(String quote) {
        List<TextSpan> spans = new ArrayList<>();
        String text = document.text();
        for (int i = text.indexOf(quote); i >= 0; i = text.indexOf(quote, i + 1)) {
            spans.add(span(i, i + quote.length()));
        }
        return spans;
    }

    private List<TextSpan> normalizedOccurrences(String normalizedQuote) {
        List<TextSpan> spans = new ArrayList<>();
        String text = normalized.text();
        for (int i = text.indexOf(normalizedQuote); i >= 0; i = text.indexOf(normalizedQuote, i + 1)) {
            int last = i + normalizedQuote.length() - 1;
            TextSpan span = span(normalized.originalStart(i), normalized.originalEnd(last));
            // A folded character such as ß -> ss can make two normalized matches cover the same original span.
            if (spans.isEmpty() || !spans.get(spans.size() - 1).equals(span)) {
                spans.add(span);
            }
        }
        return spans;
    }

    /** Converts a UTF-16 range of the document into a code-point span carrying the document's own text. */
    private TextSpan span(int utf16Start, int utf16End) {
        return new TextSpan(document.toCodePointOffset(utf16Start), document.toCodePointOffset(utf16End),
                document.text().substring(utf16Start, utf16End));
    }

    private static TextSpan choose(List<TextSpan> occurrences, Optional<TextSpan> anchor) {
        if (occurrences.size() == 1 || anchor.isEmpty()) {
            return occurrences.get(0); // occurrences are in document order
        }
        TextSpan a = anchor.get();
        return occurrences.stream()
                .min(Comparator.comparingInt((TextSpan s) -> s.distanceTo(a)).thenComparingInt(TextSpan::start))
                .orElseThrow();
    }
}
