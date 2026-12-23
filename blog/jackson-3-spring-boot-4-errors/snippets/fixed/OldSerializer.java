import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

class OldSerializer extends ValueSerializer<Money> {
    @Override
    public void serialize(Money value, JsonGenerator gen, SerializationContext context) {
        gen.writeStartObject();
        gen.writeNumberProperty("amount", value.amount());
        gen.writeStringProperty("currency", value.currency());
        gen.writeEndObject();
    }
}

record Money(java.math.BigDecimal amount, String currency) {
}
