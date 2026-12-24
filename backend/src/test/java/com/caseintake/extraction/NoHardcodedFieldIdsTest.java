package com.caseintake.extraction;

import com.caseintake.catalog.FieldDefinition;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.caseintake.extraction.ExtractionFixtures.CATALOG;
import static com.caseintake.extraction.ExtractionFixtures.REPO;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The brief: "The catalog is the only place where a field id ... is defined." This scans the production sources
 * and resources (prompt template included) for the supplied catalog's field ids:
 * <ul>
 *   <li>an id with an underscore is an identifier wherever it appears, comments included;</li>
 *   <li>a one-word id (such as an English noun) only counts as a string literal, so prose can still use the word.</li>
 * </ul>
 */
class NoHardcodedFieldIdsTest {

    private static final Path MAIN = REPO.resolve("backend/src/main");

    @Test
    void productionCodeAndPromptNameNoCatalogField() {
        List<String> hits = new ArrayList<>();
        for (Path file : files()) {
            String text = read(file);
            for (FieldDefinition f : CATALOG.fields()) {
                Pattern p = f.id().contains("_")
                        ? Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(f.id()) + "(?![A-Za-z0-9_])")
                        : Pattern.compile("\"" + Pattern.quote(f.id()) + "\"");
                if (p.matcher(text).find()) {
                    hits.add(MAIN.relativize(file) + ": " + f.id());
                }
            }
        }
        assertThat(hits).as("catalog field ids hardcoded in production files").isEmpty();
    }

    @Test
    void theScanCoversThePromptTemplateAndTheJavaSources() {
        assertThat(files()).anyMatch(p -> p.toString().endsWith("extraction-system.txt"))
                .anyMatch(p -> p.toString().endsWith("CaseAssembler.java"));
    }

    private static List<Path> files() {
        try (Stream<Path> s = Files.walk(MAIN)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".txt")
                            || p.toString().endsWith(".yml") || p.toString().endsWith(".properties"))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
