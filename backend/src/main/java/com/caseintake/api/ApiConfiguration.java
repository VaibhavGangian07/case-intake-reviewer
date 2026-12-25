package com.caseintake.api;

import com.caseintake.duplicates.DuplicateRules;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.nio.file.Path;

/**
 * The read-only API of the {@code serve} command. It holds no model, provider or pipeline bean: nothing it serves
 * can start an extraction or a model call.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ReviewDataProperties.class, DuplicateRules.class})
@Import({CatalogController.class, DocumentController.class, DuplicateController.class, ApiErrorHandler.class})
public class ApiConfiguration {

    @Bean
    ReviewData reviewData(ReviewDataProperties properties, DuplicateRules duplicateRules) {
        return new ReviewData(Path.of(properties.root()), Path.of(properties.catalog()), duplicateRules);
    }
}
