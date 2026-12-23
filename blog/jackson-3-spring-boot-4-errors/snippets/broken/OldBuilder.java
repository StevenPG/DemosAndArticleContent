import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

class OldBuilder {
    Object mapper = Jackson2ObjectMapperBuilder.json().build();
}
