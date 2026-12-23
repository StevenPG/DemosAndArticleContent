package com.stevenpg.jacksonerrors;

import org.springframework.boot.jackson.JacksonComponent;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

@JacksonComponent
public class MoneySerializer extends ValueSerializer<Money> {

    @Override
    public void serialize(Money value, JsonGenerator gen, SerializationContext context) {
        gen.writeStartObject();
        gen.writeNumberProperty("amount", value.amount());
        gen.writeStringProperty("currency", value.currency());
        gen.writeStringProperty("display", value.amount() + " " + value.currency());
        gen.writeEndObject();
    }
}
