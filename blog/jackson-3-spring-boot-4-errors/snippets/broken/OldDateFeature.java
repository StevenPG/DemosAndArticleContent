import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

class OldDateFeature {
    JsonMapper mapper = JsonMapper.builder().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();
}
