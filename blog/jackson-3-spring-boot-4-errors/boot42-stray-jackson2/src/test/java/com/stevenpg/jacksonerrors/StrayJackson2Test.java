package com.stevenpg.jacksonerrors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.module.SimpleModule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.json.JsonMapper;

/** Another library put Jackson 2 on the classpath, so old imports still compile. */
@ExtendWith(OutputCaptureExtension.class)
class StrayJackson2Test {

    static class ShoutingSerializer extends JsonSerializer<String> {
        @Override
        public void serialize(String value, JsonGenerator gen, SerializerProvider provider) throws IOException {
            gen.writeString(value.toUpperCase());
        }
    }

    /** One annotation from jackson-annotations, one from Jackson 2 databind. */
    record OldAnnotation(@JsonProperty("full_name") @JsonSerialize(using = ShoutingSerializer.class) String name) {
    }

    static class NewShoutingSerializer extends tools.jackson.databind.ValueSerializer<String> {
        @Override
        public void serialize(String value, tools.jackson.core.JsonGenerator gen,
                tools.jackson.databind.SerializationContext context) {
            gen.writeString(value.toUpperCase());
        }
    }

    record NewAnnotation(@JsonProperty("full_name")
            @tools.jackson.databind.annotation.JsonSerialize(using = NewShoutingSerializer.class) String name) {
    }

    @RestController
    static class OldTreeController {
        @GetMapping("/tree")
        JsonNode tree() {
            return new ObjectMapper().createObjectNode().put("name", "Ada");
        }

        @PostMapping("/tree")
        String tree(@RequestBody JsonNode node) {
            return node.toString();
        }
    }

    @RestController
    static class NewTreeController {
        @GetMapping("/tree")
        tools.jackson.databind.JsonNode tree() {
            return JsonMapper.shared().createObjectNode().put("name", "Ada");
        }
    }

    static class OldModuleBean {
        @Bean
        SimpleModule oldModule() {
            return new SimpleModule().addSerializer(String.class, new ShoutingSerializer());
        }
    }

    @Test
    void oldObjectMapperCannotBeInjected(CapturedOutput output) {
        assertThat(catchThrowable(() -> RunningApp.start(ReportService.class).close())).isNotNull();
        assertThat(Captured.save("objectmapper-bean-not-found", Logs.failureReport(output)))
                .contains("required a bean of type 'com.fasterxml.jackson.databind.ObjectMapper' that could not be found");
    }

    @Test
    void oldDatabindAnnotationsAreSilentlyIgnored() {
        assertThat(JsonMapper.shared().writeValueAsString(new OldAnnotation("ada"))).isEqualTo("{\"full_name\":\"ada\"}");
        assertThat(JsonMapper.shared().writeValueAsString(new NewAnnotation("ada"))).isEqualTo("{\"full_name\":\"ADA\"}");
    }

    @Test
    void oldJsonNodeIsSerializedAsABean(CapturedOutput output) throws Exception {
        try (RunningApp app = RunningApp.start(OldTreeController.class)) {
            assertThat(Captured.save("jackson2-jsonnode-response", app.get("/tree").body()))
                    .startsWith("{\"array\":false,").doesNotContain("Ada");
            assertThat(app.post("/tree", "{\"a\":1}").statusCode()).isEqualTo(500);
            Captured.save("jackson2-jsonnode-request-log", Logs.lines(output, "Type definition error"));
        }
        try (RunningApp app = RunningApp.start(NewTreeController.class)) {
            assertThat(app.get("/tree").body()).isEqualTo("{\"name\":\"Ada\"}");
        }
    }

    @Test
    void oldModuleBeansAreSilentlyIgnored() throws Exception {
        try (RunningApp app = RunningApp.start(OldModuleBean.class)) {
            assertThat(app.get("/customer").body()).isEqualTo("{\"firstName\":\"Ada\",\"lastName\":null}");
        }
    }

    @Test
    void javaTimeModuleIsTheWrongType() throws Exception {
        Javac.Result result = Javac.broken("OldJavaTimeModule.java");
        Captured.save("javac-OldJavaTimeModule", result.output());
        assertThat(result.output()).contains("incompatible types: JavaTimeModule cannot be converted to JacksonModule");
    }
}
