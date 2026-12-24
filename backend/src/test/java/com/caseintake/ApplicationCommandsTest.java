package com.caseintake;

import com.caseintake.llm.config.LlmProviderFactory;
import com.caseintake.pipeline.PipelineService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/** The two commands of the one JAR, and the separation of their contexts. */
class ApplicationCommandsTest {

    @Test
    void noArgumentsOrOnlyOptionsMeanServe() {
        assertThat(CaseIntakeApplication.command(new String[0]).name()).isEqualTo("serve");
        assertThat(CaseIntakeApplication.command(new String[]{"--server.port=9000"}).args()).containsExactly("--server.port=9000");
        assertThat(CaseIntakeApplication.command(new String[]{"serve", "--x=1"}).args()).containsExactly("--x=1");
        CaseIntakeApplication.Command pipeline = CaseIntakeApplication.command(new String[]{"pipeline", "--mode=replay"});
        assertThat(pipeline.name()).isEqualTo("pipeline");
        assertThat(pipeline.args()).containsExactly("--mode=replay");
    }

    @Test
    void serveStartsAWebServerWithoutAnyPipelineOrModelBeansAndShutsDown() {
        ConfigurableApplicationContext context = SpringApplication.run(CaseIntakeApplication.class, "--server.port=0");
        try {
            assertThat(context).isInstanceOf(WebServerApplicationContext.class);
            assertThat(((WebServerApplicationContext) context).getWebServer().getPort()).isPositive();
            assertThat(context.getBeanNamesForType(PipelineService.class)).isEmpty();
            assertThat(context.getBeanNamesForType(LlmProviderFactory.class)).isEmpty();
        } finally {
            context.close();
        }
        assertThat(context.isActive()).isFalse();
    }
}
