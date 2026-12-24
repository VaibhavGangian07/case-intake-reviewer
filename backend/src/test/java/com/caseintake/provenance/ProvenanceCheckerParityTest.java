package com.caseintake.provenance;

import com.caseintake.provenance.QuoteLocation.Located;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spans produced by {@link QuoteLocator} must pass the supplied checker's provenance check.
 *
 * <ul>
 *   <li>{@link #reproducesTheOffsetsOfTheSuppliedExampleOutput} uses the supplied D01 example, whose offsets the
 *       checker accepts: locating each of its quotes in D01 must give exactly its start and end.</li>
 *   <li>{@link #checkerAcceptsSpansFromAUnicodeDocument} runs tools/check.py's own check_provenance on spans found
 *       in a document full of emoji, accents, curly quotes, dashes and odd whitespace, including normalized
 *       matches. It needs Python 3 and is skipped without it.</li>
 * </ul>
 */
class ProvenanceCheckerParityTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void reproducesTheOffsetsOfTheSuppliedExampleOutput() throws IOException {
        Path repo = repoRoot();
        JsonNode example = JSON.readTree(repo.resolve("schema/EXAMPLE-output-D01.json").toFile());
        String documentId = example.get("document_id").asText();
        QuoteLocator locator = new QuoteLocator(
                DocumentText.fromUtf8(Files.readAllBytes(repo.resolve("documents/" + documentId + ".txt"))));

        int checked = 0;
        for (JsonNode c : example.get("cases")) {
            for (Map.Entry<String, JsonNode> field : c.get("fields").properties()) {
                for (JsonNode p : field.getValue().path("provenance")) {
                    QuoteLocation location = locator.locate(p.get("quote").asText());
                    assertThat(location).as(field.getKey()).isInstanceOf(Located.class);
                    TextSpan span = ((Located) location).span();
                    assertThat(span.start()).as(field.getKey() + " start").isEqualTo(p.get("start").asInt());
                    assertThat(span.end()).as(field.getKey() + " end").isEqualTo(p.get("end").asInt());
                    checked++;
                }
            }
        }
        assertThat(checked).isGreaterThan(10);
    }

    @Test
    void checkerAcceptsSpansFromAUnicodeDocument(@TempDir Path dir) throws Exception {
        String python = findPython();
        Assumptions.assumeTrue(python != null, "Python 3 not found on PATH; live provenance check skipped");

        String text = "\uFEFF😀 Report from Dr Zoë Ñúñez — Müller-Lüdenscheid Klinik\r\n"
                + "Patient: 𝐀.𝐁., 72 y/o 👵 woman\n"
                + "Drug: metformin 500\u00A0mg – twice daily\n"
                + "She said “my legs ache”; patient’s CK was 12 000 U/L.\n"
                + "Outcome: recovering 🙂 as of 03-04-2026.";
        Path doc = dir.resolve("unicode.txt");
        Files.write(doc, text.getBytes(StandardCharsets.UTF_8));
        QuoteLocator locator = new QuoteLocator(DocumentText.fromUtf8(Files.readAllBytes(doc)));

        List<String> quotes = List.of(
                "Dr Zoë Ñúñez",                       // exact, after BOM and emoji
                "Patient: 𝐀.𝐁., 72 y/o 👵 woman",      // exact, mathematical letters and emoji inside
                "metformin 500 mg - twice daily",     // normalized: no-break space and en dash
                "said \"my legs ache\"",              // normalized: curly double quotes
                "PATIENT'S CK WAS 12 000 U/L.",       // normalized: apostrophe, case, trailing dot
                "Klinik Patient:",                    // normalized: across \r\n
                "recovering 🙂 as of 03-04-2026");     // exact, after many supplementary characters

        ObjectNode output = JSON.createObjectNode().put("document_id", "unicode");
        ObjectNode fields = output.putArray("cases").addObject().put("case_index", 0).putObject("fields");
        for (int i = 0; i < quotes.size(); i++) {
            QuoteLocation location = locator.locate(quotes.get(i));
            assertThat(location).as(quotes.get(i)).isInstanceOf(Located.class);
            TextSpan span = ((Located) location).span();
            ArrayNode provenance = fields.putObject("q" + i).put("status", "extracted").putArray("provenance");
            provenance.addObject().put("quote", span.text()).put("start", span.start()).put("end", span.end());
        }
        Path out = dir.resolve("unicode.json");
        Files.write(out, JSON.writeValueAsBytes(output));

        Process process = new ProcessBuilder(python, resource("checker_provenance.py").toString(),
                repoRoot().toString(), doc.toString(), out.toString())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        byte[] stdout = process.getInputStream().readAllBytes();
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();

        JsonNode results = JSON.readTree(new String(stdout, StandardCharsets.UTF_8));
        assertThat(results).hasSize(quotes.size());
        for (JsonNode r : results) {
            assertThat(r.get("ok").asBoolean()).as(r.get("field").asText() + ": " + r.get("reason").asText()).isTrue();
        }
    }

    private static Path repoRoot() {
        for (Path p = Path.of("").toAbsolutePath(); p != null; p = p.getParent()) {
            if (Files.exists(p.resolve("tools/check.py"))) return p;
        }
        throw new IllegalStateException("tools/check.py not found above the working directory");
    }

    private static Path resource(String name) throws URISyntaxException {
        return Path.of(Objects.requireNonNull(ProvenanceCheckerParityTest.class.getResource("/provenance/" + name)).toURI());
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
}
