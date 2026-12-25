package com.caseintake.pipeline;

import com.caseintake.duplicates.DuplicateRules;
import com.caseintake.llm.Sleeper;
import com.caseintake.llm.config.LlmProviderFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** The pipeline's beans. Time and the live provider are beans so tests can replace them; nothing else is. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DuplicateRules.class)
public class PipelineConfiguration {

    @Bean
    Clock pipelineClock() {
        return Clock.systemUTC();
    }

    @Bean
    Sleeper pipelineSleeper() {
        return Sleeper.SYSTEM;
    }

    @Bean
    LiveProviderSource liveProviderSource(LlmProviderFactory factory) {
        return factory::createProvider;
    }

    @Bean
    PipelineService pipelineService(LlmProviderFactory factory, LiveProviderSource providers, Clock clock, Sleeper sleeper,
                                    DuplicateRules duplicateRules) {
        return new PipelineService(factory, providers, clock, sleeper, duplicateRules);
    }
}
