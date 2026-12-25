package com.caseintake.api;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Where {@code serve} reads from, as the pipeline lays it out. Plain strings, turned into paths with
 * {@link java.nio.file.Path#of}: Spring's own String-to-Path conversion treats a relative value as a resource
 * location (for "." the classpath root inside the JAR), while these are file system paths, relative to the working
 * directory like the {@code pipeline} command's.
 *
 * @param root    repository root, holding documents/, out/, out-meta/ and fixtures/ (default: the working directory)
 * @param catalog the catalog, relative to {@code root} unless absolute; pass another one to see how the committed
 *                outputs hold up against a changed catalog
 */
@ConfigurationProperties("app.data")
public record ReviewDataProperties(@DefaultValue(".") String root,
                                   @DefaultValue("catalog/field_catalog.json") String catalog) {
}
