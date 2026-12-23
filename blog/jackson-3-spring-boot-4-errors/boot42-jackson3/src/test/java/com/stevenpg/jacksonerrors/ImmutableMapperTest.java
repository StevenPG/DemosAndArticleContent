package com.stevenpg.jacksonerrors;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import org.springframework.context.annotation.Bean;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/** {@code registerModule} and friends are gone, because mappers cannot change after build(). */
class ImmutableMapperTest {

    static class ShoutingSerializer extends ValueSerializer<String> {
        @Override
        public void serialize(String value, JsonGenerator gen, SerializationContext context) {
            gen.writeString(value.toUpperCase());
        }
    }

    static class ModuleBean {
        @Bean
        JacksonModule shoutingModule() {
            return new SimpleModule("shouting").addSerializer(String.class, new ShoutingSerializer());
        }
    }

    @Test
    void rebuildMakesANewMapperAndLeavesTheOldOneAlone() {
        JsonMapper original = JsonMapper.builder().build();
        JsonMapper indented = original.rebuild().enable(SerializationFeature.INDENT_OUTPUT).build();

        assertThat(indented).isNotSameAs(original);
        assertThat(indented.isEnabled(SerializationFeature.INDENT_OUTPUT)).isTrue();
        assertThat(original.isEnabled(SerializationFeature.INDENT_OUTPUT)).isFalse();
    }

    @Test
    void moduleBeansAreRegisteredForYou() throws Exception {
        try (RunningApp app = RunningApp.start(ModuleBean.class)) {
            assertThat(app.get("/customer").body()).isEqualTo("{\"firstName\":\"ADA\",\"lastName\":null}");
        }
    }
}
