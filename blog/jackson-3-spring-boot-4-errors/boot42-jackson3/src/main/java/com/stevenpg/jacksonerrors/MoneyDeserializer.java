package com.stevenpg.jacksonerrors;

import org.springframework.boot.jackson.JacksonComponent;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;

/** Reads "49.99 USD" or {"amount": 49.99, "currency": "USD"}. */
@JacksonComponent
public class MoneyDeserializer extends ValueDeserializer<Money> {

    @Override
    public Money deserialize(JsonParser parser, DeserializationContext context) {
        JsonNode node = context.readTree(parser);
        if (node.isString()) {
            String[] parts = node.stringValue().split(" ");
            if (parts.length != 2) {
                return context.reportInputMismatch(this, "Expected money as '49.99 USD' but got '%s'", node.stringValue());
            }
            return new Money(new java.math.BigDecimal(parts[0]), parts[1]);
        }
        return new Money(node.required("amount").decimalValue(), node.required("currency").stringValue());
    }
}
