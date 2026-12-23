package com.stevenpg.jacksonerrors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

/** FAIL_ON_NULL_FOR_PRIMITIVES is on by default in Jackson 3. */
@ExtendWith(OutputCaptureExtension.class)
class NullPrimitivesTest {

    static final String NULL = "{\"sku\":\"A1\",\"quantity\":null}";
    static final String MISSING = "{\"sku\":\"A1\"}";
    static final String ZERO = "{\"sku\":\"A1\",\"quantity\":0}";

    static class Customizer {
        @Bean
        JsonMapperBuilderCustomizer allowNullPrimitives() {
            return builder -> builder.disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
        }
    }

    record WrapperLine(String sku, Integer quantity) {
        WrapperLine {
            quantity = quantity == null ? 1 : quantity;
        }
    }

    record NullsAsEmptyLine(String sku, @JsonSetter(nulls = Nulls.AS_EMPTY) int quantity) {
    }

    static class BeanLine {
        public String sku;
        public int quantity = 1;
    }

    @Test
    void nullAndMissingValuesBothFail(CapturedOutput output) throws Exception {
        Throwable failure = catchThrowable(() -> JsonMapper.shared().readValue(NULL, OrderLine.class));
        Captured.save("null-primitive", failure.toString());
        assertThat(failure).isInstanceOf(MismatchedInputException.class)
                .hasMessageContaining("Cannot map `null` into type `int`");

        // A record component that is absent fails the same way as an explicit null.
        assertThat(catchThrowable(() -> JsonMapper.shared().readValue(MISSING, OrderLine.class)))
                .hasMessage(failure.getMessage());

        try (RunningApp app = RunningApp.start(null)) {
            assertThat(app.post("/lines", NULL).statusCode()).isEqualTo(400);
            assertThat(app.post("/lines", MISSING).statusCode()).isEqualTo(400);
            Captured.save("null-primitive-http-log", Logs.lines(output, "HttpMessageNotReadableException").lines().findFirst().orElseThrow());
        }
    }

    @Test
    void aMissingFieldOnAPlainBeanIsFine() {
        BeanLine line = JsonMapper.shared().readValue(MISSING, BeanLine.class);
        assertThat(line.quantity).isEqualTo(1);
        assertThat(catchThrowable(() -> JsonMapper.shared().readValue(NULL, BeanLine.class)))
                .hasMessageContaining("Cannot map `null` into type `int`");
    }

    @Test
    void propertyRestoresTheOldBehaviour() throws Exception {
        try (RunningApp app = RunningApp.start(null, "spring.jackson.deserialization.fail-on-null-for-primitives=false")) {
            assertThat(app.post("/lines", NULL).body()).isEqualTo(ZERO);
            assertThat(app.post("/lines", MISSING).body()).isEqualTo(ZERO);
        }
    }

    @Test
    void customizerRestoresTheOldBehaviour() throws Exception {
        try (RunningApp app = RunningApp.start(Customizer.class)) {
            assertThat(app.post("/lines", NULL).body()).isEqualTo(ZERO);
        }
    }

    @Test
    void fixingTheTypeInstead() {
        assertThat(JsonMapper.shared().readValue(NULL, WrapperLine.class).quantity()).isEqualTo(1);
        assertThat(JsonMapper.shared().readValue(MISSING, WrapperLine.class).quantity()).isEqualTo(1);
        assertThat(JsonMapper.shared().readValue(NULL, NullsAsEmptyLine.class).quantity()).isZero();
    }
}
