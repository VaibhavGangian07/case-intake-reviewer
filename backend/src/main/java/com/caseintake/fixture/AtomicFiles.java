package com.caseintake.fixture;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * Writes files so a reader sees either the old content or the complete new content, never a partial file: the
 * content goes to a temporary file in the same directory, is flushed to disk, and is then renamed over the
 * target. If writing fails or is interrupted, the target is untouched and the temporary file is removed (or, after
 * a crash, left behind under a name {@link #isTemporary} recognises).
 */
public final class AtomicFiles {

    private static final String TEMP_SUFFIX = ".tmp";

    /** Produces a file's content; may fail part-way. */
    @FunctionalInterface
    public interface Content {
        void writeTo(OutputStream out) throws IOException;
    }

    private AtomicFiles() {
    }

    /** Writes or replaces {@code target}. */
    public static void replace(Path target, byte[] bytes) throws IOException {
        replace(target, out -> out.write(bytes));
    }

    /** Writes or replaces {@code target}. */
    public static void replace(Path target, Content content) throws IOException {
        Path temp = writeTemp(target, content);
        try {
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * Writes {@code target}, which must not exist yet.
     *
     * @throws FileAlreadyExistsException if it does; it is left unchanged
     */
    public static void createNew(Path target, byte[] bytes) throws IOException {
        if (Files.exists(target)) {
            throw new FileAlreadyExistsException(target.toString());
        }
        Path temp = writeTemp(target, out -> out.write(bytes));
        try {
            Files.move(temp, target); // without REPLACE_EXISTING: fails rather than overwrite
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** True for a temporary file this class writes, e.g. one left behind by a crash. */
    public static boolean isTemporary(Path file) {
        String name = file.getFileName().toString();
        return name.startsWith(".") && name.endsWith(TEMP_SUFFIX);
    }

    private static Path writeTemp(Path target, Content content) throws IOException {
        Path dir = target.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path temp = Files.createTempFile(dir, "." + target.getFileName() + ".", TEMP_SUFFIX);
        try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
             OutputStream out = Channels.newOutputStream(channel)) {
            content.writeTo(out);
            out.flush();
            channel.force(true);
        } catch (IOException | RuntimeException | Error e) {
            Files.deleteIfExists(temp);
            throw e;
        }
        return temp;
    }
}
