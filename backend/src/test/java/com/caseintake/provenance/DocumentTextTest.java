package com.caseintake.provenance;

import org.junit.jupiter.api.Test;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentTextTest {

    @Test
    void asciiOffsetsAreTheSameInBothCountings() {
        DocumentText doc = DocumentText.of("Mrs M.K., a 54-year-old woman");
        assertThat(doc.codePointLength()).isEqualTo(29);
        assertThat(doc.toCodePointOffset(12)).isEqualTo(12);
        assertThat(doc.toUtf16Index(12)).isEqualTo(12);
        assertThat(doc.slice(12, 23)).isEqualTo("54-year-old");
    }

    @Test
    void emojiCountsAsOneCodePointButTwoUtf16Units() {
        DocumentText doc = DocumentText.of("😀 rash 🩺 on day 2");
        assertThat(doc.text().length()).isEqualTo(19);
        assertThat(doc.codePointLength()).isEqualTo(17);
        int rashUtf16 = doc.text().indexOf("rash");            // 3: the emoji is two UTF-16 units
        assertThat(rashUtf16).isEqualTo(3);
        assertThat(doc.toCodePointOffset(rashUtf16)).isEqualTo(2);
        int dayUtf16 = doc.text().indexOf("day");
        assertThat(doc.toCodePointOffset(dayUtf16)).isEqualTo(dayUtf16 - 2);
        assertThat(doc.slice(2, 6)).isEqualTo("rash");
        assertThat(doc.toUtf16Index(doc.toCodePointOffset(dayUtf16))).isEqualTo(dayUtf16);
    }

    @Test
    void combiningMarksAreSeparateCodePointsAsInPython() {
        DocumentText doc = DocumentText.of("cafe\u0301 au lait"); // e + combining acute: 2 code points
        assertThat(doc.codePointLength()).isEqualTo(13);
        assertThat(doc.slice(0, 5)).isEqualTo("cafe\u0301");
    }

    @Test
    void decodesUtf8KeepingLineEndingsAndByteOrderMarkLikeTheChecker() throws CharacterCodingException {
        byte[] bytes = "\uFEFFline one\r\nline two\n".getBytes(StandardCharsets.UTF_8);
        DocumentText doc = DocumentText.fromUtf8(bytes);
        assertThat(doc.text()).startsWith("\uFEFF").contains("\r\n");
        assertThat(doc.codePointLength()).isEqualTo(20);
    }

    @Test
    void rejectsMalformedUtf8InsteadOfReplacingIt() {
        byte[] bytes = {'o', 'k', (byte) 0xC3, (byte) 0x28};
        assertThatThrownBy(() -> DocumentText.fromUtf8(bytes)).isInstanceOf(CharacterCodingException.class);
    }

    @Test
    void rejectsOffsetsOutsideTheText() {
        DocumentText doc = DocumentText.of("😀abc");
        assertThatThrownBy(() -> doc.toUtf16Index(5)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> doc.toCodePointOffset(-1)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> doc.slice(3, 2)).isInstanceOf(IndexOutOfBoundsException.class);
    }
}
