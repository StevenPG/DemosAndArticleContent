package com.stevenpg.jacksonerrors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.json.JsonMapper;

/** Nothing fails to compile or start here. The JSON is just different. */
@ExtendWith(OutputCaptureExtension.class)
class ChangedDefaultsTest {

    static final String TRAILING = "{\"sku\":\"A1\",\"quantity\":1} {}";

    @Test
    void jsonChangesWithoutAnyError(CapturedOutput output) throws Exception {
        try (RunningApp app = RunningApp.start(null)) {
            String ticket = Captured.save("ticket", app.get("/ticket").body());
            assertThat(ticket).isEqualTo("{\"assigneeId\":7,\"status\":\"Open\",\"title\":\"Broken build\"}");

            assertThat(app.post("/lines", TRAILING).statusCode()).isEqualTo(400);
            Captured.save("trailing-tokens-http-log", Logs.lines(output, "FAIL_ON_TRAILING_TOKENS"));
        }
    }

    @Test
    void enumsAreReadWithToStringToo() {
        JsonMapper mapper = JsonMapper.shared();
        assertThat(mapper.readValue("\"Open\"", Ticket.Status.class)).isEqualTo(Ticket.Status.OPEN);
        Throwable failure = catchThrowable(() -> mapper.readValue("\"OPEN\"", Ticket.Status.class));
        Captured.save("enum-read", String.valueOf(failure));
        assertThat(failure).isInstanceOf(InvalidFormatException.class);

        JsonMapper byName = mapper.rebuild().disable(EnumFeature.READ_ENUMS_USING_TO_STRING).build();
        assertThat(byName.readValue("\"OPEN\"", Ticket.Status.class)).isEqualTo(Ticket.Status.OPEN);
    }

    enum Annotated {
        @JsonProperty("OPEN")
        OPEN;

        @Override
        public String toString() {
            return "Open";
        }
    }

    @Test
    void annotatedEnumsDoNotDependOnTheDefault() {
        assertThat(JsonMapper.shared().writeValueAsString(Annotated.OPEN)).isEqualTo("\"OPEN\"");
        assertThat(JsonMapper.shared().readValue("\"OPEN\"", Annotated.class)).isEqualTo(Annotated.OPEN);
    }

    @Test
    void individualPropertiesRestoreEachDefault() throws Exception {
        try (RunningApp app = RunningApp.start(null,
                "spring.jackson.mapper.sort-properties-alphabetically=false",
                "spring.jackson.datatype.enum.write-enums-using-to-string=false",
                "spring.jackson.datatype.enum.read-enums-using-to-string=false",
                "spring.jackson.deserialization.fail-on-trailing-tokens=false")) {
            assertThat(app.get("/ticket").body())
                    .isEqualTo("{\"title\":\"Broken build\",\"status\":\"OPEN\",\"assigneeId\":7}");
            assertThat(app.post("/lines", TRAILING).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void useJackson2DefaultsRestoresAllOfThem() throws Exception {
        try (RunningApp app = RunningApp.start(null, "spring.jackson.use-jackson2-defaults=true")) {
            // Byte for byte what boot35-baseline returns.
            assertThat(app.get("/ticket").body())
                    .isEqualTo("{\"title\":\"Broken build\",\"status\":\"OPEN\",\"assigneeId\":7}");
            assertThat(app.get("/dates").body()).isEqualTo("{\"utilDate\":\"2026-12-15T09:30:00.000+00:00\","
                    + "\"instant\":\"2026-12-15T09:30:00Z\",\"localDate\":\"2026-12-15\","
                    + "\"offsetDateTime\":\"2026-12-15T09:30:00-05:00\","
                    + "\"zonedDateTime\":\"2026-12-15T04:30:00-05:00\",\"duration\":\"PT1H30M\"}");
            assertThat(app.post("/lines", "{\"sku\":\"A1\",\"quantity\":null}").body())
                    .isEqualTo("{\"sku\":\"A1\",\"quantity\":0}");
            assertThat(app.post("/lines", TRAILING).statusCode()).isEqualTo(200);
        }
    }
}
