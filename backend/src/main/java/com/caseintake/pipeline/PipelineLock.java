package com.caseintake.pipeline;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Optional;

/**
 * One pipeline run at a time per repository: an operating-system lock on {@code .run/pipeline.lock}. The OS
 * releases it when the process ends, even after a crash, so a stale lock file never blocks a later run; the file
 * itself stays and means nothing on its own.
 */
public final class PipelineLock implements AutoCloseable {

    public static final String FILE = "pipeline.lock";

    private final FileChannel channel;
    private final FileLock lock;

    private PipelineLock(FileChannel channel, FileLock lock) {
        this.channel = channel;
        this.lock = lock;
    }

    /** The lock, or empty if another run (in this or another process) holds it. Never waits. */
    public static Optional<PipelineLock> tryAcquire(Path runDir) throws IOException {
        Files.createDirectories(runDir);
        FileChannel channel = FileChannel.open(runDir.resolve(FILE), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            FileLock lock = channel.tryLock();
            if (lock != null) {
                return Optional.of(new PipelineLock(channel, lock));
            }
        } catch (OverlappingFileLockException e) {
            // held by this JVM
        } catch (IOException | RuntimeException e) {
            channel.close();
            throw e;
        }
        channel.close();
        return Optional.empty();
    }

    @Override
    public void close() throws IOException {
        try {
            lock.release();
        } finally {
            channel.close();
        }
    }
}
