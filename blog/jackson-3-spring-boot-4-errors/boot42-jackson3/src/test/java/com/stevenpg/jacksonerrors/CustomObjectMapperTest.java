package com.stevenpg.jacksonerrors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.NoUniqueBeanDefinitionException;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/** A custom {@code @Bean ObjectMapper} is silently ignored. */
class CustomObjectMapperTest {

    static final String CUSTOMIZED = "{\"first_name\":\"Ada\"}";

    static JsonMapper.Builder configure(JsonMapper.Builder builder) {
        return builder
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .changeDefaultPropertyInclusion(value -> value.withValueInclusion(JsonInclude.Include.NON_NULL));
    }

    static class ObjectMapperBean {
        @Bean
        ObjectMapper objectMapper() {
            return configure(JsonMapper.builder()).build();
        }
    }

    static class PrimaryObjectMapperBean {
        @Bean
        @Primary
        ObjectMapper objectMapper() {
            return configure(JsonMapper.builder()).build();
        }
    }

    static class JsonMapperBean {
        @Bean
        JsonMapper jsonMapper() {
            return configure(JsonMapper.builder()).build();
        }
    }

    static class JsonMapperBeanFromBootBuilder {
        @Bean
        JsonMapper jsonMapper(JsonMapper.Builder builder) {
            return configure(builder).build();
        }
    }

    static class Customizer {
        @Bean
        JsonMapperBuilderCustomizer jsonCustomizer() {
            return CustomObjectMapperTest::configure;
        }
    }

    @RestController
    static class ProblemController {
        @GetMapping("/problem")
        ProblemDetail problem() {
            ProblemDetail detail = ProblemDetail.forStatus(400);
            detail.setProperty("orderId", 42);
            return detail;
        }
    }

    @Import({ JsonMapperBean.class, ProblemController.class })
    static class JsonMapperBeanWithProblem {
    }

    @Import({ Customizer.class, ProblemController.class })
    static class CustomizerWithProblem {
    }

    @Test
    void objectMapperBeanIsIgnoredWithoutAnyWarning() throws Exception {
        try (RunningApp app = RunningApp.start(ObjectMapperBean.class)) {
            String json = Captured.save("custom-objectmapper-ignored", app.get("/customer").body());
            assertThat(json).isEqualTo("{\"firstName\":\"Ada\",\"lastName\":null}");

            assertThat(app.context().getBeanNamesForType(ObjectMapper.class))
                    .containsExactlyInAnyOrder("objectMapper", "jacksonJsonMapper");
            // Injecting ObjectMapper by type gives you Boot's mapper too, because it is @Primary.
            assertThat(app.context().getBean(ObjectMapper.class))
                    .isSameAs(app.context().getBean("jacksonJsonMapper"));
        }
    }

    @Test
    void addingPrimaryStopsTheAppFromStarting() {
        Throwable failure = catchThrowable(() -> RunningApp.start(PrimaryObjectMapperBean.class).close());
        Throwable root = failure;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        Captured.save("custom-objectmapper-primary", root.toString());
        assertThat(root).isInstanceOf(NoUniqueBeanDefinitionException.class)
                .hasMessageContaining("more than one 'primary' bean found among candidates");
    }

    @Test
    void jsonMapperReturnTypeFixesIt() throws Exception {
        try (RunningApp app = RunningApp.start(JsonMapperBean.class)) {
            assertThat(app.get("/customer").body()).isEqualTo(CUSTOMIZED);
            assertThat(app.context().getBeanNamesForType(ObjectMapper.class)).containsExactly("jsonMapper");
        }
    }

    @Test
    void customizerFixesItAndKeepsBootsDefaults() throws Exception {
        try (RunningApp app = RunningApp.start(Customizer.class)) {
            assertThat(app.get("/customer").body()).isEqualTo(CUSTOMIZED);
        }
    }

    @Test
    void handBuiltJsonMapperIgnoresSpringJacksonProperties() throws Exception {
        String indent = "spring.jackson.serialization.indent-output=true";
        try (RunningApp app = RunningApp.start(JsonMapperBean.class, indent)) {
            assertThat(app.get("/customer").body()).isEqualTo(CUSTOMIZED);
        }
        try (RunningApp app = RunningApp.start(JsonMapperBeanFromBootBuilder.class, indent)) {
            assertThat(app.get("/customer").body()).isEqualTo("{\n  \"first_name\" : \"Ada\"\n}");
        }
        try (RunningApp app = RunningApp.start(Customizer.class, indent)) {
            assertThat(app.get("/customer").body()).isEqualTo("{\n  \"first_name\" : \"Ada\"\n}");
        }
    }

    @Test
    void handBuiltJsonMapperAlsoLosesTheProblemDetailMixin() throws Exception {
        try (RunningApp app = RunningApp.start(JsonMapperBeanWithProblem.class)) {
            String json = Captured.save("problem-detail-hand-built-mapper", app.get("/problem").body());
            assertThat(json).contains("\"properties\":{");
        }
        try (RunningApp app = RunningApp.start(CustomizerWithProblem.class)) {
            String json = Captured.save("problem-detail-customizer", app.get("/problem").body());
            assertThat(json).contains("\"order").doesNotContain("\"properties\"");
        }
    }
}
