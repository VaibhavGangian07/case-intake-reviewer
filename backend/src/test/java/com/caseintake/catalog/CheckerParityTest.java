package com.caseintake.catalog;

import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Java's {@link ValueValidator} must give the same verdict as the supplied checker's {@code Catalog.validate}
 * on every boundary case in {@code parity/cases.json}.
 *
 * <ul>
 *   <li>{@link #javaAgreesWithRecordedCheckerVerdict} always runs: the verdicts in cases.json were recorded by
 *       running tools/check.py through parity/checker_verdicts.py.</li>
 *   <li>{@link #javaAgreesWithLiveChecker} runs tools/check.py itself, now, on every case, and also proves the
 *       recorded verdicts are still the checker's. It needs Python 3 and is skipped without it.</li>
 * </ul>
 */
class CheckerParityTest {

    /** Parses each case's raw JSON text the way Python's json.loads does, including NaN and Infinity. */
    private static final JsonMapper PYTHON_LIKE_JSON = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_NON_NUMERIC_NUMBERS)
            .build();

    private static final Path PARITY_DIR = resourceDir();
    private static final FieldCatalog CATALOG = CatalogLoader.load(PARITY_DIR.resolve("parity-catalog.json"));
    private static final List<Case> CASES = readCases();

    record Case(int index, String field, String raw, boolean accepted, String why) {
        @Override
        public String toString() {
            return "#" + index + " " + field + " " + raw + " -> " + (accepted ? "accepted" : "rejected") + " (" + why + ")";
        }
    }

    static Stream<Arguments> cases() {
        return CASES.stream().map(Arguments::of);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void javaAgreesWithRecordedCheckerVerdict(Case c) {
        assertThat(javaAccepts(c)).as(c.toString()).isEqualTo(c.accepted());
    }

    @Test
    void javaAgreesWithLiveChecker() throws Exception {
        String python = findPython();
        Assumptions.assumeTrue(python != null, "Python 3 not found on PATH; live parity check skipped");

        Path repo = TestFiles.repoRoot();
        Process process = new ProcessBuilder(python, PARITY_DIR.resolve("checker_verdicts.py").toString(),
                repo.toString(), PARITY_DIR.resolve("parity-catalog.json").toString(),
                PARITY_DIR.resolve("cases.json").toString())
                .redirectError(ProcessBuilder.Redirect.DISCARD) // check.py may print FutureWarnings
                .start();
        byte[] out = process.getInputStream().readAllBytes();
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as("checker_verdicts.py exit code").isZero();

        JsonNode verdicts = TestFiles.JSON.readTree(new String(out, StandardCharsets.UTF_8));
        assertThat(verdicts.size()).isEqualTo(CASES.size());
        List<String> javaDiffers = new ArrayList<>();
        List<String> recordStale = new ArrayList<>();
        for (Case c : CASES) {
            boolean checker = verdicts.get(c.index()).get("accepted").booleanValue();
            if (checker != javaAccepts(c)) javaDiffers.add(c + ", live checker says " + checker);
            if (checker != c.accepted()) recordStale.add(c + ", live checker says " + checker);
        }
        assertThat(javaDiffers).as("cases where Java and the live checker disagree").isEmpty();
        assertThat(recordStale).as("recorded verdicts that are no longer the checker's").isEmpty();
    }

    @Test
    void everyPatternOfTheSuppliedCatalogIsCoveredByTheParityCases() {
        List<String> parityPatterns = CATALOG.fields().stream()
                .map(f -> f.validation().pattern()).filter(Objects::nonNull).map(PythonPattern::source).toList();
        CatalogLoader.load(TestFiles.suppliedCatalog()).fields().stream()
                .map(f -> f.validation().pattern()).filter(Objects::nonNull)
                .forEach(p -> assertThat(parityPatterns).contains(p.source()));
    }

    @Test
    void everyFieldTypeIsCoveredByTheParityCases() {
        List<FieldType> covered = CASES.stream()
                .map(c -> CATALOG.field(c.field()).orElseThrow().type()).distinct().toList();
        assertThat(covered).containsExactlyInAnyOrder(FieldType.values());
    }

    private static boolean javaAccepts(Case c) {
        try {
            JsonNode value = PYTHON_LIKE_JSON.readTree(c.raw());
            return ValueValidator.validate(CATALOG, c.field(), value).isEmpty();
        } catch (IOException e) {
            throw new UncheckedIOException("case " + c + " has unreadable raw JSON", e);
        }
    }

    private static String findPython() {
        for (String candidate : List.of("python3", "python", "py")) {
            try {
                Process p = new ProcessBuilder(candidate, "--version").redirectErrorStream(true).start();
                String version = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                if (p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0 && version.startsWith("Python 3")) {
                    return candidate;
                }
            } catch (IOException | InterruptedException e) {
                // not installed under this name; try the next
            }
        }
        return null;
    }

    private static List<Case> readCases() {
        try {
            JsonNode root = TestFiles.JSON.readTree(PARITY_DIR.resolve("cases.json").toFile());
            List<Case> cases = new ArrayList<>();
            int i = 0;
            for (JsonNode c : root.get("cases")) {
                cases.add(new Case(i++, c.get("field").asText(), c.get("raw").asText(),
                        c.get("accepted").booleanValue(), c.get("why").asText()));
            }
            return cases;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path resourceDir() {
        try {
            return Path.of(Objects.requireNonNull(CheckerParityTest.class.getResource("/parity/cases.json")).toURI())
                    .getParent();
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
