package com.caseintake.pipeline;

import com.caseintake.fixture.RecordedExtractor.Mode;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The {@code pipeline} command's options. Every path is relative to {@code --root} (default: the working
 * directory), which holds {@code documents/}, {@code catalog/}, {@code fixtures/}, {@code out/}, {@code out-meta/}
 * and {@code .run/}.
 *
 * @param springArgs options handed to Spring unchanged ({@code --app.*}, {@code --spring.*}, {@code --logging.*}),
 *                   e.g. {@code --app.llm.limits.requests-per-minute=5}
 */
public record PipelineOptions(Path root, Mode mode, Optional<Path> catalog, boolean includeStretch,
                              List<String> only, List<String> springArgs) {

    public static final String USAGE = """
            Usage: pipeline [options]
              --mode=replay           rebuild out/ from fixtures only; never calls the model (default)
              --mode=record-missing   reuse fitting fixtures; call the model only for documents without one
              --mode=refresh          call the model for every selected document
              --include-stretch       also process documents/stretch/ (a document without a .txt
                                      version, such as S03, is written as unsupported_format)
              --only=ID[,ID...]       process only these documents (core or stretch)
              --catalog=PATH          catalog to use (default: catalog/field_catalog.json)
              --root=PATH             repository root (default: the working directory)
              --app.llm.*=VALUE       override an LLM setting, e.g. --app.llm.limits.requests-per-minute=5
              --help                  show this text
            Exit codes: 0 success, 1 a document failed, 2 usage or setup error.
            """;

    /** The command line is wrong; the message says how. */
    public static final class UsageException extends Exception {
        public UsageException(String message) {
            super(message);
        }
    }

    /** {@code --help} was given. */
    public static final class HelpRequested extends Exception {
    }

    public static PipelineOptions parse(String[] args) throws UsageException, HelpRequested {
        Path root = Path.of("");
        Mode mode = Mode.REPLAY;
        Path catalog = null;
        boolean includeStretch = false;
        Set<String> only = new LinkedHashSet<>();
        List<String> spring = new ArrayList<>();
        for (String arg : args) {
            if (arg.equals("--help") || arg.equals("-h")) {
                throw new HelpRequested();
            } else if (arg.startsWith("--app.") || arg.startsWith("--spring.") || arg.startsWith("--logging.")) {
                spring.add(arg);
            } else if (arg.equals("--include-stretch")) {
                includeStretch = true;
            } else if (arg.startsWith("--mode=")) {
                mode = mode(value(arg));
            } else if (arg.startsWith("--catalog=")) {
                catalog = Path.of(value(arg));
            } else if (arg.startsWith("--root=")) {
                root = Path.of(value(arg));
            } else if (arg.startsWith("--only=")) {
                for (String id : value(arg).split(",")) {
                    if (id.isBlank()) throw new UsageException("--only has an empty document id");
                    only.add(id.strip());
                }
            } else {
                throw new UsageException("unknown option '" + arg + "'");
            }
        }
        return new PipelineOptions(root, mode, Optional.ofNullable(catalog), includeStretch, List.copyOf(only),
                List.copyOf(spring));
    }

    public Path documentsDir() {
        return root.resolve("documents");
    }

    public Path catalogPath() {
        return catalog.orElse(root.resolve("catalog").resolve("field_catalog.json"));
    }

    public Path fixturesDir() {
        return root.resolve("fixtures");
    }

    public Path outDir() {
        return root.resolve("out");
    }

    public Path outMetaDir() {
        return root.resolve("out-meta");
    }

    public Path runDir() {
        return root.resolve(".run");
    }

    /** The mode as written on the command line, e.g. {@code record-missing}. */
    public static String modeName(Mode mode) {
        return mode.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static Mode mode(String value) throws UsageException {
        for (Mode m : Mode.values()) {
            if (modeName(m).equals(value)) return m;
        }
        throw new UsageException("--mode must be replay, record-missing or refresh, not '" + value + "'");
    }

    private static String value(String arg) throws UsageException {
        String value = arg.substring(arg.indexOf('=') + 1);
        if (value.isBlank()) throw new UsageException(arg.substring(0, arg.indexOf('=')) + " needs a value");
        return value;
    }
}
