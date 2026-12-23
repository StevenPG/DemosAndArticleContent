package com.stevenpg.jacksonerrors;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.jackson2.autoconfigure.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;

/** Staying on Jackson 2 with the deprecated spring-boot-jackson2 module. */
@ExtendWith(OutputCaptureExtension.class)
@SuppressWarnings("removal")
class BothJacksonsTest {

    static final String PREFER_JACKSON_2 = "spring.http.converters.preferred-json-mapper=jackson2";
    static final String JACKSON_2_TICKET = "{\"title\":\"Broken build\",\"status\":\"OPEN\",\"assigneeId\":7}";
    static final String JACKSON_3_TICKET = "{\"assigneeId\":7,\"status\":\"Open\",\"title\":\"Broken build\"}";

    static class OldCustomizer {
        @Bean
        Jackson2ObjectMapperBuilderCustomizer customizer() {
            return builder -> builder.indentOutput(true);
        }
    }

    @Test
    void addingTheModuleDoesNotSwitchYourEndpointsBack() throws Exception {
        try (RunningApp app = RunningApp.start(null)) {
            assertThat(app.get("/ticket").body()).isEqualTo(JACKSON_3_TICKET);
            // But a Jackson 2 ObjectMapper can be injected again.
            assertThat(app.context().getBean(com.fasterxml.jackson.databind.ObjectMapper.class)).isNotNull();
            assertThat(app.context().getBean(tools.jackson.databind.json.JsonMapper.class)).isNotNull();
        }
    }

    @Test
    void preferredMapperPropertySwitchesThemBack() throws Exception {
        try (RunningApp app = RunningApp.start(null, PREFER_JACKSON_2)) {
            assertThat(app.get("/ticket").body()).isEqualTo(JACKSON_2_TICKET);
            assertThat(app.get("/dates").body()).contains("\"utilDate\":\"2026-12-15T09:30:00.000+00:00\"");
        }
    }

    @Test
    void jackson2ReadsItsOwnPropertyPrefix() throws Exception {
        try (RunningApp app = RunningApp.start(null, PREFER_JACKSON_2,
                "spring.jackson.property-naming-strategy=SNAKE_CASE")) {
            assertThat(app.get("/customer").body()).contains("firstName");
        }
        try (RunningApp app = RunningApp.start(null, PREFER_JACKSON_2,
                "spring.jackson2.property-naming-strategy=SNAKE_CASE")) {
            assertThat(app.get("/customer").body()).contains("first_name");
        }
    }

    @Test
    void oldCustomizerWorksFromItsNewPackage() throws Exception {
        try (RunningApp app = RunningApp.start(OldCustomizer.class, PREFER_JACKSON_2)) {
            assertThat(app.get("/ticket").body()).contains("\n  \"title\" : \"Broken build\"");
        }
        Javac.Result result = Javac.broken("DeprecatedJackson2Customizer.java");
        Captured.save("javac-DeprecatedJackson2Customizer", result.output());
        assertThat(result.exitCode()).isZero();
        assertThat(result.output()).contains("[removal]");
    }

    /** spring-boot-properties-migrator is on this module's classpath, and it reports this key but not the parser one. */
    @Test
    void propertiesMigratorDoesNotNoticeTheParserKey(CapturedOutput output) {
        RunningApp.start(null, "spring.jackson.parser.allow-comments=true").close();
        assertThat(output).doesNotContain("spring.jackson.parser");

        RunningApp.start(null, "spring.jackson.joda-date-time-format=yyyy").close();
        assertThat(output).contains("spring.jackson.joda-date-time-format");
    }

    /** Compares the enums themselves, so the article's tables come from the jars and not from memory. */
    @Test
    void featureDifferences() throws Exception {
        StringBuilder out = new StringBuilder();
        compare(out, com.fasterxml.jackson.databind.SerializationFeature.class,
                tools.jackson.databind.SerializationFeature.class);
        compare(out, com.fasterxml.jackson.databind.DeserializationFeature.class,
                tools.jackson.databind.DeserializationFeature.class);
        compare(out, com.fasterxml.jackson.databind.MapperFeature.class, tools.jackson.databind.MapperFeature.class);
        for (Class<?> moved : List.of(tools.jackson.databind.cfg.DateTimeFeature.class,
                tools.jackson.databind.cfg.EnumFeature.class)) {
            out.append("\n").append(moved.getName()).append("\n");
            defaults(moved).forEach((name, on) -> out.append("  ").append(name).append(" = ").append(on).append("\n"));
        }
        String text = Captured.save("feature-differences", out.toString());
        assertThat(text).contains("changed  FAIL_ON_NULL_FOR_PRIMITIVES: false -> true",
                "gone     WRITE_DATES_AS_TIMESTAMPS");
    }

    private static void compare(StringBuilder out, Class<?> jackson2, Class<?> jackson3) throws Exception {
        Map<String, Object> before = defaults(jackson2);
        Map<String, Object> after = defaults(jackson3);
        out.append("\n").append(jackson3.getName()).append("\n");
        before.forEach((name, on) -> {
            if (!after.containsKey(name)) {
                out.append("  gone     ").append(name).append("\n");
            }
            else if (!after.get(name).equals(on)) {
                out.append("  changed  ").append(name).append(": ").append(on).append(" -> ").append(after.get(name)).append("\n");
            }
        });
    }

    private static Map<String, Object> defaults(Class<?> feature) throws Exception {
        Map<String, Object> defaults = new TreeMap<>();
        for (Object constant : feature.getEnumConstants()) {
            defaults.put(((Enum<?>) constant).name(), feature.getMethod("enabledByDefault").invoke(constant));
        }
        return defaults;
    }
}
