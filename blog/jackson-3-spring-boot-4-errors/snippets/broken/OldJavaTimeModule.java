import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import tools.jackson.databind.json.JsonMapper;

class OldJavaTimeModule {
    JsonMapper mapper = JsonMapper.builder().addModule(new JavaTimeModule()).build();
}
