import java.io.IOException;
import java.util.Map;

import tools.jackson.databind.json.JsonMapper;

class CatchIOException {
    Map<?, ?> read(JsonMapper mapper, String json) {
        try {
            return mapper.readValue(json, Map.class);
        }
        catch (IOException ex) {
            return Map.of();
        }
    }
}
