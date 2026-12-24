package com.caseintake.provenance;

import java.util.Locale;

/**
 * Text in the form used for the fallback match, with a map from every normalized character back to the original
 * characters it came from, so a match in normalized text can be turned back into a span of the original.
 *
 * <p>The normalization covers at least what the checker's {@code norm()} ignores, and nothing fuzzy:
 * <ul>
 *   <li>every run of whitespace (Python's {@code \s}, which includes the no-break space) becomes one space;</li>
 *   <li>case is folded ({@code ß} becomes {@code ss}, the Kelvin sign {@code k}), close to Python's {@code casefold()};</li>
 *   <li>every dash and the minus sign become {@code -};</li>
 *   <li>curly single quotes and apostrophes become {@code '}, curly double quotes become {@code "}.</li>
 * </ul>
 * Trailing dots are removed from quotes only (see {@link #ofQuote}), as the checker does.
 */
final class NormalizedText {

    private final String text;
    /** For each char of {@link #text}: the UTF-16 range [start, end) of the original it came from. */
    private final int[] originalStart;
    private final int[] originalEnd;

    private NormalizedText(String text, int[] originalStart, int[] originalEnd) {
        this.text = text;
        this.originalStart = originalStart;
        this.originalEnd = originalEnd;
    }

    /** Normalizes a whole document, keeping the map back to it. */
    static NormalizedText of(String original) {
        StringBuilder out = new StringBuilder(original.length());
        // One code point folds to at most 3 chars (e.g. U+0390 -> 3 chars); 4x leaves room.
        int[] starts = new int[original.length() * 4 + 4];
        int[] ends = new int[original.length() * 4 + 4];
        int i = 0;
        while (i < original.length()) {
            int cp = original.codePointAt(i);
            int next = i + Character.charCount(cp);
            if (isWhitespace(cp)) {
                int runEnd = next;
                while (runEnd < original.length() && isWhitespace(original.codePointAt(runEnd))) {
                    runEnd += Character.charCount(original.codePointAt(runEnd));
                }
                starts[out.length()] = i;
                ends[out.length()] = runEnd;
                out.append(' ');
                i = runEnd;
                continue;
            }
            String folded = fold(cp);
            for (int k = 0; k < folded.length(); k++) {
                starts[out.length()] = i;
                ends[out.length()] = next;
                out.append(folded.charAt(k));
            }
            i = next;
        }
        int n = out.length();
        return new NormalizedText(out.toString(), java.util.Arrays.copyOf(starts, n), java.util.Arrays.copyOf(ends, n));
    }

    /** Normalizes a quote: the document normalization, then outer spaces and trailing dots removed. */
    static String ofQuote(String quote) {
        String s = of(quote).text.strip();
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '.') end--;
        return s.substring(0, end).strip();
    }

    String text() {
        return text;
    }

    /** UTF-16 index in the original where normalized char {@code index} begins. */
    int originalStart(int index) {
        return originalStart[index];
    }

    /** UTF-16 index in the original just after normalized char {@code index}. */
    int originalEnd(int index) {
        return originalEnd[index];
    }

    /** Python's {@code \s} on a str: Java whitespace plus the no-break spaces and NEL. */
    static boolean isWhitespace(int cp) {
        return Character.isWhitespace(cp) || Character.isSpaceChar(cp) || cp == 0x85;
    }

    private static String fold(int cp) {
        if (Character.getType(cp) == Character.DASH_PUNCTUATION || cp == 0x2212) {
            return "-";
        }
        switch (cp) {
            case 0x2018, 0x2019, 0x201A, 0x201B, 0x2032 -> {
                return "'";
            }
            case 0x201C, 0x201D, 0x201E, 0x201F, 0x2033 -> {
                return "\"";
            }
            default -> {
                // Upper then lower case approximates Unicode case folding: ß -> SS -> ss, ſ -> S -> s.
                return new String(Character.toChars(cp)).toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT);
            }
        }
    }
}
