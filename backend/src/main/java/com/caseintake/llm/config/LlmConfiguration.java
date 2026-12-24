package com.caseintake.llm.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Binds {@code app.llm.*} and offers the {@link LlmProviderFactory}. No provider is created here: the key is read
 * only when the pipeline asks the factory for one.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(LlmProperties.class)
public class LlmConfiguration {

    @Bean
    LlmProviderFactory llmProviderFactory(LlmProperties properties) {
        return new LlmProviderFactory(properties, System::getenv);
    }
}
