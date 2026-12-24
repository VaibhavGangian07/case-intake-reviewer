package com.caseintake.pipeline;

import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs the {@code pipeline} command: parse the options, start the pipeline context (no web server), call
 * {@link PipelineService#run} once, close the context and return the exit code.
 */
public final class PipelineLauncher {

    public static final int EXIT_OK = 0;
    public static final int EXIT_FAILED = 1;
    public static final int EXIT_USAGE = 2;

    private PipelineLauncher() {
    }

    public static int launch(String[] args) {
        return launch(args, System.out, System.err);
    }

    /**
     * @param extraSources more configuration for the context, e.g. a test's replacement of the live provider
     */
    public static int launch(String[] args, PrintStream out, PrintStream err, Class<?>... extraSources) {
        PipelineOptions options;
        try {
            options = PipelineOptions.parse(args);
        } catch (PipelineOptions.HelpRequested e) {
            out.print(PipelineOptions.USAGE);
            return EXIT_OK;
        } catch (PipelineOptions.UsageException e) {
            err.println("pipeline: " + e.getMessage());
            err.print(PipelineOptions.USAGE);
            return EXIT_USAGE;
        }

        List<Class<?>> sources = new ArrayList<>(List.of(PipelineApplication.class));
        sources.addAll(List.of(extraSources));
        SpringApplication application = new SpringApplication(sources.toArray(Class<?>[]::new));
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setRegisterShutdownHook(false);

        ConfigurableApplicationContext context;
        try {
            context = application.run(options.springArgs().toArray(String[]::new));
        } catch (RuntimeException e) {
            err.println("pipeline: cannot start: " + rootMessage(e));
            return EXIT_USAGE;
        }
        try (context) {
            PipelineReport report = context.getBean(PipelineService.class).run(options);
            report.lines().forEach(report.exitCode() == EXIT_OK ? out::println : err::println);
            return report.exitCode();
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        return t.getMessage();
    }
}
