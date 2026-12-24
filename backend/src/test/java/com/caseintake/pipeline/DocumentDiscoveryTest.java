package com.caseintake.pipeline;

import com.caseintake.extraction.ExtractionFixtures;
import com.caseintake.pipeline.DocumentDiscovery.Discovery;
import com.caseintake.pipeline.DocumentDiscovery.SourceDocument;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Discovery over the supplied {@code documents/} folder, as the real pipeline sees it. */
class DocumentDiscoveryTest {

    private static final Path DOCUMENTS = ExtractionFixtures.REPO.resolve("documents");

    @Test
    void byDefaultTheEightCoreTextDocuments() throws Exception {
        Discovery d = DocumentDiscovery.discover(DOCUMENTS, false, List.of());
        assertThat(d.documents()).extracting(SourceDocument::id)
                .containsExactly("D01", "D02", "D03", "D04", "D05", "D06", "D07", "D08");
        assertThat(d.documents()).noneMatch(SourceDocument::stretch);
        assertThat(d.unsupported()).isEmpty();
    }

    @Test
    void withStretchTheThreeTextStretchDocumentsAndS03AsUnsupported() throws Exception {
        Discovery d = DocumentDiscovery.discover(DOCUMENTS, true, List.of());
        assertThat(d.documents()).extracting(SourceDocument::id).hasSize(11).contains("S01", "S02", "S04").doesNotContain("S03");
        assertThat(d.unsupported()).containsExactly("S03");
    }

    @Test
    void onlySelectsCoreOrStretchById() throws Exception {
        assertThat(DocumentDiscovery.discover(DOCUMENTS, false, List.of("S02", "D05")).documents())
                .extracting(SourceDocument::id).containsExactly("D05", "S02");
        assertThat(DocumentDiscovery.discover(DOCUMENTS, false, List.of("S03")).unsupported()).containsExactly("S03");
        assertThatThrownBy(() -> DocumentDiscovery.discover(DOCUMENTS, false, List.of("D09")))
                .isInstanceOf(DocumentDiscovery.DiscoveryException.class).hasMessageContaining("no document D09");
    }
}
