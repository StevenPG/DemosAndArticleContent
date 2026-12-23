import tools.jackson.core.JsonProcessingException;
import tools.jackson.databind.JsonMappingException;
import tools.jackson.databind.json.JsonMapper;

class OldExceptions {
    String write(JsonMapper mapper, Object value) throws JsonProcessingException {
        return mapper.writeValueAsString(value);
    }
}
