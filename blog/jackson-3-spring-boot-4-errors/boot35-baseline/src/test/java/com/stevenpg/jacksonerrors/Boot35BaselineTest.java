package com.stevenpg.jacksonerrors;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.context.annotation.Bean;

/** What the same code did before the upgrade. Every assertion here changes in Boot 4. */
class Boot35BaselineTest {

    static class CustomObjectMapper {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper()
                    .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                    .setSerializationInclusion(JsonInclude.Include.NON_NULL);
        }
    }

    @Test
    void customObjectMapperBeanReplacesTheAutoConfiguredOne() throws Exception {
        try (RunningApp app = RunningApp.start(CustomObjectMapper.class)) {
            String json = app.get("/customer").body();
            Captured.save("custom-objectmapper", json);
            assertThat(json).isEqualTo("{\"first_name\":\"Ada\"}");
            assertThat(app.context().getBeanNamesForType(ObjectMapper.class)).containsExactly("objectMapper");
        }
    }

    @Test
    void defaultsBeforeTheUpgrade() throws Exception {
        try (RunningApp app = RunningApp.start(null)) {
            assertThat(app.post("/lines", "{\"sku\":\"A1\",\"quantity\":null}").body())
                    .isEqualTo("{\"sku\":\"A1\",\"quantity\":0}");
            assertThat(app.post("/lines", "{\"sku\":\"A1\"}").body())
                    .isEqualTo("{\"sku\":\"A1\",\"quantity\":0}");
            assertThat(app.post("/lines", "{\"sku\":\"A1\",\"quantity\":1} {}").statusCode()).isEqualTo(200);

            String dates = Captured.save("dates", app.get("/dates").body());
            assertThat(dates).contains("\"utilDate\":\"2026-12-15T09:30:00.000+00:00\"");

            String ticket = Captured.save("ticket", app.get("/ticket").body());
            assertThat(ticket).isEqualTo("{\"title\":\"Broken build\",\"status\":\"OPEN\",\"assigneeId\":7}");
        }
    }

    @Test
    void oldPropertyNamesWorkHere() throws Exception {
        try (RunningApp app = RunningApp.start(null,
                "spring.jackson.serialization.write-dates-as-timestamps=true",
                "spring.jackson.parser.allow-comments=true")) {
            assertThat(app.get("/dates").body()).contains("\"utilDate\":1797327000000");
            assertThat(app.post("/lines", "/* note */ {\"sku\":\"A1\",\"quantity\":2}").statusCode()).isEqualTo(200);
        }
    }

    @Test
    void catchIOExceptionCatchesBadJson(@TempDir Path dir) throws Exception {
        Path file = Files.writeString(dir.resolve("settings.json"), "{\"sku\":");
        String result;
        try {
            String json = Files.readString(file);
            result = new ObjectMapper().readValue(json, OrderLine.class).toString();
        }
        catch (IOException ex) {
            result = "fallback";
        }
        assertThat(result).isEqualTo("fallback");
    }

    @Test
    void enumsUseTheirNames() throws Exception {
        assertThat(new ObjectMapper().readValue("\"OPEN\"", Ticket.Status.class)).isEqualTo(Ticket.Status.OPEN);
    }

    @Test
    void handMadeMappersWriteTimestamps() throws Exception {
        assertThat(new ObjectMapper().writeValueAsString(Dates.sample().utilDate())).isEqualTo("1797327000000");
        assertThat(new ObjectMapper().registerModule(new JavaTimeModule()).writeValueAsString(Dates.sample().localDate()))
                .isEqualTo("[2026,12,15]");
    }

    @Test
    void treeModelCoercion() throws Exception {
        JsonNode node = new ObjectMapper().readTree("{\"sku\":\"abc\",\"quantity\":5,\"note\":null}");
        assertThat(node.get("sku").asInt()).isZero();
        assertThat(node.get("quantity").textValue()).isNull();
        assertThat(node.get("note").asText()).isEqualTo("null");
    }
}
