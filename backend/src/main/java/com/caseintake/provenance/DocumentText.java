package com.caseintake.provenance;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * The text of one source document, with conversions between the two ways of counting positions in it.
 *
 * <p>Java strings index UTF-16 code units: an emoji or any other character outside the Basic Multilingual Plane
 * takes two. The output schema and the checker count Unicode code points ({@code text[start:end]} in Python), where
 * every character takes one. All offsets this package returns are code points; UTF-16 indices stay internal.
 *
 * <p>The text is exactly the decoded bytes, as the checker reads them ({@code encoding="utf-8", newline=""}): line
 * endings are not translated and a byte-order mark, if present, stays as the first character.
 */
public final class DocumentText {

    private final String text;
    /** True when no character needs two UTF-16 units, so both kinds of offset are the same number. */
    private final boolean bmpOnly;
    private final int codePointLength;

    private DocumentText(String text) {
        this.text = text;
        this.codePointLength = text.codePointCount(0, text.length());
        this.bmpOnly = codePointLength == text.length();
    }

    public static DocumentText of(String text) {
        return new DocumentText(text);
    }

    /** Decodes UTF-8 strictly: malformed bytes are an error, never silently replaced. */
    public static DocumentText fromUtf8(byte[] bytes) throws CharacterCodingException {
        String decoded = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
        return new DocumentText(decoded);
    }

    public String text() {
        return text;
    }

    /** Length in code points, the checker's {@code len(text)}. */
    public int codePointLength() {
        return codePointLength;
    }

    /** Converts a UTF-16 index into this text to a code-point offset. */
    public int toCodePointOffset(int utf16Index) {
        checkRange(utf16Index, text.length());
        return bmpOnly ? utf16Index : text.codePointCount(0, utf16Index);
    }

    /** Converts a code-point offset to the UTF-16 index of the same position. */
    public int toUtf16Index(int codePointOffset) {
        checkRange(codePointOffset, codePointLength);
        return bmpOnly ? codePointOffset : text.offsetByCodePoints(0, codePointOffset);
    }

    /** The text between two code-point offsets, the checker's {@code text[start:end]}. */
    public String slice(int codePointStart, int codePointEnd) {
        if (codePointStart > codePointEnd) {
            throw new IndexOutOfBoundsException("start " + codePointStart + " is after end " + codePointEnd);
        }
        return text.substring(toUtf16Index(codePointStart), toUtf16Index(codePointEnd));
    }

    private static void checkRange(int index, int length) {
        if (index < 0 || index > length) {
            throw new IndexOutOfBoundsException("offset " + index + " outside 0.." + length);
        }
    }
}
