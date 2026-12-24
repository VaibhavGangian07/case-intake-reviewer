package com.caseintake.extraction;

import com.caseintake.provenance.DocumentText;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static com.caseintake.extraction.ExtractionFixtures.CATALOG;
import static com.caseintake.extraction.ExtractionFixtures.REPO;
import static org.assertj.core.api.Assertions.assertThat;

/** The prompt's safeguards, checked on every supplied text document, core and stretch. */
class ExtractionPromptDocumentsTest {

    static List<Path> documents() {
        try (Stream<Path> s = Files.walk(REPO.resolve("documents"))) {
            return s.filter(p -> p.toString().endsWith(".txt")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("documents")
    void eachDocumentTravelsVerbatimInsideTagsItCannotContain(Path path) throws IOException {
        DocumentText document = DocumentText.fromUtf8(Files.readAllBytes(path)); // strict UTF-8, as the pipeline reads
        String id = path.getFileName().toString().replace(".txt", "");
        String tag = ExtractionPrompt.tagName(document);
        String input = ExtractionPrompt.request(CATALOG, id, document).input();

        assertThat(document.text()).doesNotContain(tag);
        assertThat(input).isEqualTo("Document id: " + id + "\n<" + tag + ">\n" + document.text() + "\n</" + tag + ">");
        assertThat(input.indexOf("</" + tag + ">")).isEqualTo(input.length() - tag.length() - 3);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("documents")
    void noDocumentTextReachesTheSystemInstruction(Path path) throws IOException {
        DocumentText document = DocumentText.fromUtf8(Files.readAllBytes(path));
        String system = ExtractionPrompt.request(CATALOG, "X", document).systemInstruction();
        assertThat(system).isEqualTo(ExtractionPrompt.systemInstruction(CATALOG));
        // A distinctive line of the document must not appear in the instruction.
        String longestLine = document.text().lines().max((a, b) -> Integer.compare(a.length(), b.length())).orElse("");
        assertThat(system).doesNotContain(longestLine);
    }
}
