import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;

class OldDeserializer extends ValueDeserializer<Money> {
    @Override
    public Money deserialize(JsonParser parser, DeserializationContext context) {
        JsonNode node = context.readTree(parser);
        return new Money(node.required("amount").decimalValue(), node.required("currency").stringValue());
    }
}

record Money(java.math.BigDecimal amount, String currency) {
}
