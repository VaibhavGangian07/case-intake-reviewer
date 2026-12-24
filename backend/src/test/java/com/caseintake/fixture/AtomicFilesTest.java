package com.caseintake.fixture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AtomicFilesTest {

    @TempDir
    Path dir;

    @Test
    void replaceWritesAndReplacesWholeFiles() throws Exception {
        Path target = dir.resolve("sub/out.json");
        AtomicFiles.replace(target, "one".getBytes(StandardCharsets.UTF_8));
        AtomicFiles.replace(target, "two".getBytes(StandardCharsets.UTF_8));
        assertThat(Files.readString(target)).isEqualTo("two");
        assertThat(onlyFiles(target.getParent())).containsExactly("out.json");
    }

    @Test
    void aWriteInterruptedPartWayLeavesTheOldFileAndNoTemporaryFile() throws Exception {
        Path target = dir.resolve("out.json");
        AtomicFiles.replace(target, "valid".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> AtomicFiles.replace(target, out -> {
            out.write("half of a new fi".getBytes(StandardCharsets.UTF_8));
            throw new IOException("disk full");
        })).hasMessage("disk full");

        assertThat(Files.readString(target)).isEqualTo("valid");
        assertThat(onlyFiles(dir)).containsExactly("out.json");
    }

    @Test
    void createNewNeverOverwrites() throws Exception {
        Path target = dir.resolve("attempt-0001.json");
        AtomicFiles.createNew(target, "first".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> AtomicFiles.createNew(target, "second".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(FileAlreadyExistsException.class);
        assertThat(Files.readString(target)).isEqualTo("first");
        assertThat(onlyFiles(dir)).containsExactly("attempt-0001.json");
    }

    @Test
    void recognisesItsOwnTemporaryFiles() {
        assertThat(AtomicFiles.isTemporary(Path.of(".attempt-0002.json.123.tmp"))).isTrue();
        assertThat(AtomicFiles.isTemporary(Path.of("attempt-0002.json"))).isFalse();
    }

    private static Stream<String> onlyFilesStream(Path dir) throws IOException {
        return Files.list(dir).map(p -> p.getFileName().toString()).sorted();
    }

    private static java.util.List<String> onlyFiles(Path dir) throws IOException {
        try (Stream<String> s = onlyFilesStream(dir)) {
            return s.toList();
        }
    }
}
