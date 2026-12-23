package com.stevenpg.jacksonerrors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import tools.jackson.databind.json.JsonMapper;

/** Boot's own renames: customizer, auto-configuration class and spring.jackson.* keys. */
@ExtendWith(OutputCaptureExtension.class)
class BootPropertiesTest {

    static final String COMMENTED = "/* note */ {\"sku\":\"A1\",\"quantity\":2}";

    @Test
    void oldParserPropertyIsSilentlyIgnored(CapturedOutput output) throws Exception {
        try (RunningApp app = RunningApp.start(null, "spring.jackson.parser.allow-comments=true")) {
            assertThat(app.post("/lines", COMMENTED).statusCode()).isEqualTo(400);
            assertThat(output).doesNotContain("spring.jackson.parser");
        }
        try (RunningApp app = RunningApp.start(null, "spring.jackson.json.read.allow-java-comments=true")) {
            assertThat(app.post("/lines", COMMENTED).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void oldGeneratorPropertyIsSilentlyIgnored() throws Exception {
        try (RunningApp app = RunningApp.start(null, "spring.jackson.generator.write-numbers-as-strings=true")) {
            assertThat(app.get("/ticket").body()).contains("\"assigneeId\":7");
        }
        try (RunningApp app = RunningApp.start(null, "spring.jackson.json.write.write-numbers-as-strings=true")) {
            assertThat(app.get("/ticket").body()).contains("\"assigneeId\":\"7\"");
        }
    }

    @ParameterizedTest
    @CsvSource({
            "serialization.write-dates-as-timestamps, datatype.datetime.write-dates-as-timestamps",
            "serialization.write-durations-as-timestamps, datatype.datetime.write-durations-as-timestamps",
            "deserialization.adjust-dates-to-context-time-zone, datatype.datetime.adjust-dates-to-context-time-zone",
            "serialization.write-enums-using-to-string, datatype.enum.write-enums-using-to-string",
            "deserialization.read-unknown-enum-values-as-null, datatype.enum.read-unknown-enum-values-as-null" })
    void movedKeysFailUntilRenamed(String oldKey, String newKey, CapturedOutput output) {
        assertThat(catchThrowable(() -> RunningApp.start(null, "spring.jackson." + oldKey + "=true").close())).isNotNull();
        assertThat(Logs.failureReport(output)).contains("No enum constant tools.jackson.databind.");
        RunningApp.start(null, "spring.jackson." + newKey + "=true").close();
    }

    @Test
    void movedEnumFeatureStopsTheAppFromStarting(CapturedOutput output) throws Exception {
        assertThat(catchThrowable(() -> RunningApp
                .start(null, "spring.jackson.deserialization.read-unknown-enum-values-as-null=true").close())).isNotNull();
        assertThat(Captured.save("property-read-unknown-enum", Logs.failureReport(output)))
                .contains("No enum constant tools.jackson.databind.DeserializationFeature.read-unknown-enum-values-as-null");
        RunningApp.start(null, "spring.jackson.datatype.enum.read-unknown-enum-values-as-null=true").close();
    }

    @Test
    void singleValueAsArrayIsStillADeserializationFeature(CapturedOutput output) {
        assertThat(catchThrowable(() -> RunningApp
                .start(null, "spring.jackson.json.read.ACCEPT_SINGLE_VALUE_AS_ARRAY=true").close())).isNotNull();
        assertThat(Logs.failureReport(output)).contains("No enum constant tools.jackson.core.json.JsonReadFeature");
        RunningApp.start(null, "spring.jackson.deserialization.accept-single-value-as-array=true").close();
    }

    @Test
    void excludingTheOldAutoConfigurationNameDoesNothing() {
        try (RunningApp app = RunningApp.start(null,
                "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration")) {
            assertThat(app.context().getBeanNamesForType(JsonMapper.class)).isNotEmpty();
        }
        try (RunningApp app = RunningApp.start(null,
                "spring.autoconfigure.exclude=org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration")) {
            assertThat(app.context().getBeanNamesForType(JsonMapper.class)).isEmpty();
        }
    }

    @Test
    void jackson2BuilderNeedsJackson2OnTheClasspath() {
        // What code compiled against Jackson 2 runs into when the jar is missing.
        Throwable failure = catchThrowable(
                () -> Class.forName("org.springframework.http.converter.json.Jackson2ObjectMapperBuilder"));
        Captured.save("jackson2-builder-runtime", Captured.causes(failure));
        assertThat(failure).isInstanceOf(NoClassDefFoundError.class)
                .hasMessageContaining("com/fasterxml/jackson/databind");
    }
}
