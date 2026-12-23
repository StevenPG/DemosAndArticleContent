import java.util.Map;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

class CatchIOException {
    Map<?, ?> read(JsonMapper mapper, String json) {
        try {
            return mapper.readValue(json, Map.class);
        }
        catch (JacksonException ex) {
            return Map.of();
        }
    }
}
