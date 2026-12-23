import java.io.IOException;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;

class HalfMigratedDeserializer extends ValueDeserializer<Money> {
    @Override
    public Money deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        JsonNode node = parser.getCodec().readTree(parser);
        return new Money(node.get("amount").decimalValue(), node.get("currency").asText());
    }
}

record Money(java.math.BigDecimal amount, String currency) {
}
