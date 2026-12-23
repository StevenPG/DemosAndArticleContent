package com.stevenpg.jacksonerrors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import org.springframework.context.annotation.Import;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.exc.JsonNodeException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

/** JsonDeserializer and JsonSerializer became ValueDeserializer and ValueSerializer. */
class SerializersTest {

    @Import({ MoneySerializer.class, MoneyDeserializer.class })
    static class MoneyConfig {
    }

    record Invoice(Money total) {
    }

    @Test
    void migratedComponentsArePickedUpByBoot() {
        try (RunningApp app = RunningApp.start(MoneyConfig.class)) {
            JsonMapper mapper = app.context().getBean(JsonMapper.class);
            Invoice expected = new Invoice(new Money(new BigDecimal("49.99"), "USD"));

            assertThat(mapper.readValue("{\"total\":\"49.99 USD\"}", Invoice.class)).isEqualTo(expected);
            assertThat(mapper.readValue("{\"total\":{\"amount\":49.99,\"currency\":\"USD\"}}", Invoice.class))
                    .isEqualTo(expected);
            assertThat(mapper.writeValueAsString(expected))
                    .isEqualTo("{\"total\":{\"amount\":49.99,\"currency\":\"USD\",\"display\":\"49.99 USD\"}}");

            assertThat(catchThrowable(() -> mapper.readValue("{\"total\":\"free\"}", Invoice.class)))
                    .isInstanceOf(MismatchedInputException.class)
                    .hasMessageContaining("Expected money as '49.99 USD' but got 'free'");
        }
    }

    @Test
    void treeModelAccessorsAreStricter() {
        JsonNode node = JsonMapper.shared().readTree("{\"sku\":\"abc\",\"quantity\":5,\"note\":null}");

        Throwable asInt = catchThrowable(() -> node.get("sku").asInt());
        Throwable stringValue = catchThrowable(() -> node.get("quantity").stringValue());
        Captured.save("jsonnode-coercion", asInt + "\n" + stringValue);
        assertThat(asInt).isInstanceOf(JsonNodeException.class);
        assertThat(stringValue).isInstanceOf(JsonNodeException.class);

        assertThat(node.get("sku").asInt(0)).isZero();
        assertThat(node.get("quantity").asString()).isEqualTo("5");
        assertThat(node.get("note").asString()).isEmpty();
    }
}
