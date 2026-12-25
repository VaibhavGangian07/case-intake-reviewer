package com.caseintake.api;

import com.caseintake.CaseIntakeApplication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;

import static com.caseintake.extraction.ExtractionFixtures.REPO;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code serve} with a relative data root resolves it against the working directory, as {@code java -jar ... serve}
 * from the repository root does. (Spring's own String-to-Path conversion would have turned a relative root into a
 * classpath location.) Reads the committed data and writes nothing.
 */
class ServeFromWorkingDirectoryTest {

    @Test
    void aRelativeRootIsTheWorkingDirectorysFolder() throws Exception {
        String relativeRoot = Path.of("").toAbsolutePath().relativize(REPO).toString();
        ConfigurableApplicationContext context = SpringApplication.run(CaseIntakeApplication.class,
                "--server.port=0", "--app.data.root=" + (relativeRoot.isEmpty() ? "." : relativeRoot));
        try {
            int port = ((WebServerApplicationContext) context).getWebServer().getPort();
            HttpResponse<String> health = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/health")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(health.statusCode()).as(health.body()).isEqualTo(200);
            assertThat(health.body()).contains("\"status\":\"ok\"", "\"documents\":" + CommittedData.LISTED.size());
        } finally {
            context.close();
        }
    }
}
