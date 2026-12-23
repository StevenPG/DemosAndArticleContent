package com.stevenpg.jacksonerrors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import tools.jackson.databind.json.JsonMapper;

/** JavaTimeModule is built in, and the date features moved to DateTimeFeature. */
@ExtendWith(OutputCaptureExtension.class)
class DatesTest {

    @Test
    void javaTimeWorksWithNoModule() throws Exception {
        String plain = JsonMapper.builder().build().writeValueAsString(Dates.sample());
        assertThat(plain).contains("\"instant\":\"2026-12-15T09:30:00Z\"", "\"localDate\":\"2026-12-15\"",
                "\"duration\":\"PT1H30M\"");
        assertThat(JsonMapper.shared().readValue(plain, Dates.class).instant()).isEqualTo(Dates.sample().instant());
    }

    @Test
    void utilDateNowEndsInZ() throws Exception {
        try (RunningApp app = RunningApp.start(null)) {
            String json = Captured.save("dates", app.get("/dates").body());
            assertThat(json).contains("\"utilDate\":\"2026-12-15T09:30:00.000Z\"");
        }
        try (RunningApp app = RunningApp.start(null, "spring.jackson.datatype.datetime.write-utc-as-offset=true")) {
            assertThat(app.get("/dates").body()).contains("\"utilDate\":\"2026-12-15T09:30:00.000+00:00\"");
        }
    }

    @Test
    void oldDatePropertyStopsTheAppFromStarting(CapturedOutput output) {
        Throwable failure = catchThrowable(
                () -> RunningApp.start(null, "spring.jackson.serialization.write-dates-as-timestamps=false").close());
        assertThat(failure).isNotNull();
        String report = Captured.save("property-write-dates-as-timestamps", Logs.failureReport(output));
        assertThat(report).contains("No enum constant tools.jackson.databind.SerializationFeature.write-dates-as-timestamps");
    }

    @Test
    void newDatePropertyWorks() throws Exception {
        try (RunningApp app = RunningApp.start(null, "spring.jackson.datatype.datetime.write-dates-as-timestamps=true")) {
            String json = Captured.save("dates-as-timestamps", app.get("/dates").body());
            assertThat(json).contains("\"utilDate\":1797327000000", "\"localDate\":[2026,12,15]");
        }
    }
}
