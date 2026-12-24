package com.caseintake.provenance;

/**
 * A located quote: code-point offsets into the document, end exclusive, and the document's own text between them.
 * {@code text} is what the output records as the provenance quote, so {@code document[start:end] == text} always
 * holds, whatever the model wrote.
 */
public record TextSpan(int start, int end, String text) {

    public TextSpan {
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("invalid span [" + start + ", " + end + ")");
        }
    }

    /** Characters between the two spans; 0 when they touch or overlap. */
    public int distanceTo(TextSpan other) {
        if (other.start >= end) return other.start - end;
        if (start >= other.end) return start - other.end;
        return 0;
    }
}
