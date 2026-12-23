import tools.jackson.core.JacksonException;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.json.JsonMapper;

class OldExceptions {
    String write(JsonMapper mapper, Object value) {
        try {
            return mapper.writeValueAsString(value);
        }
        catch (DatabindException ex) {
            throw new IllegalStateException("Could not map " + value.getClass(), ex);
        }
        catch (JacksonException ex) {
            throw new IllegalStateException("Could not write JSON", ex);
        }
    }
}
