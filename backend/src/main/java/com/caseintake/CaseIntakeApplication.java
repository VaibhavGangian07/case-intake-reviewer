package com.caseintake;

import com.caseintake.api.ApiConfiguration;
import com.caseintake.pipeline.PipelineLauncher;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Import;

import java.util.Arrays;

/**
 * Entry point of the one backend JAR, with two commands, each in its own Spring application context:
 * <ul>
 *   <li>{@code serve} (the default): the read-only API ({@link ApiConfiguration}) over the committed outputs. It
 *       never calls a model and holds no LLM or pipeline beans.</li>
 *   <li>{@code pipeline [options]}: a non-web context that runs one extraction pass and exits with 0 (success),
 *       1 (a document failed) or 2 (usage or setup error). See {@link PipelineLauncher}.</li>
 * </ul>
 * This class is also the configuration of the {@code serve} context. It does not scan for components, so the
 * pipeline's and the LLM's beans never enter it; it imports only the API.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import(ApiConfiguration.class)
public class CaseIntakeApplication {

    public static final String SERVE = "serve";
    public static final String PIPELINE = "pipeline";

    /** A parsed command line: the command and the arguments that follow it. */
    record Command(String name, String[] args) {
    }

    public static void main(String[] args) {
        Command command = command(args);
        switch (command.name()) {
            case SERVE -> SpringApplication.run(CaseIntakeApplication.class, command.args());
            case PIPELINE -> System.exit(PipelineLauncher.launch(command.args()));
            default -> {
                System.err.println("Unknown command '" + command.name() + "'. Usage: [serve] [--spring options] | "
                        + PIPELINE + " [options]; '" + PIPELINE + " --help' lists the options.");
                System.exit(PipelineLauncher.EXIT_USAGE);
            }
        }
    }

    /** No arguments, or options only, mean {@code serve}. */
    static Command command(String[] args) {
        if (args.length == 0 || args[0].startsWith("--")) {
            return new Command(SERVE, args);
        }
        return new Command(args[0], Arrays.copyOfRange(args, 1, args.length));
    }
}
