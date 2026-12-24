package com.caseintake.pipeline;

import com.caseintake.llm.config.LlmConfiguration;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Import;

/**
 * Configuration of the {@code pipeline} context: the LLM settings and factory plus the pipeline's own beans,
 * nothing of the web application. Started by {@link PipelineLauncher} without a web server.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import({LlmConfiguration.class, PipelineConfiguration.class})
public class PipelineApplication {
}
