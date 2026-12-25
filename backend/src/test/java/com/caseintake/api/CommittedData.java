package com.caseintake.api;

import com.caseintake.fixture.Sha256;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static com.caseintake.extraction.ExtractionFixtures.REPO;

/**
 * A copy of the committed data (documents, catalog, out/, out-meta/, fixtures/) in a temporary repository root,
 * so tests can break it without touching the real files.
 */
final class CommittedData {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final List<String> CORE = List.of("D01", "D02", "D03", "D04", "D05", "D06", "D07", "D08");
    /** The stretch documents with a committed output: the API lists them after the core ones. */
    static final List<String> STRETCH = List.of("S01", "S02", "S03", "S04");
    /** The one supplied document without a text version (an image-only PDF). */
    static final String NO_TEXT = "S03";
    static final List<String> LISTED = java.util.stream.Stream.concat(CORE.stream(), STRETCH.stream()).toList();
    private static final List<String> FOLDERS = List.of("documents", "catalog", "out", "out-meta", "fixtures");

    private CommittedData() {
    }

    static Path copyTo(Path root) {
        for (String folder : FOLDERS) {
            copyTree(REPO.resolve(folder), root.resolve(folder));
        }
        return root;
    }

    static ReviewData reviewData(Path root) {
        return new ReviewData(root, Path.of("catalog/field_catalog.json"));
    }

    static JsonNode json(Path file) {
        try {
            return JSON.readTree(file.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String text(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void write(Path file, String content) {
        try {
            Files.writeString(file, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Every file under {@code root} with its SHA-256, to show that nothing was written. */
    static Map<String, String> snapshot(Path root) {
        Map<String, String> files = new TreeMap<>();
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.filter(Files::isRegularFile).toList()) {
                files.put(root.relativize(p).toString(), Sha256.ofFile(p));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return files;
    }

    private static void copyTree(Path from, Path to) {
        try (Stream<Path> s = Files.walk(from)) {
            for (Path p : s.toList()) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(p, target);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
