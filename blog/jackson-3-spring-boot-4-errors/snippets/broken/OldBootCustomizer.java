import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;

class OldBootCustomizer {
    @Bean
    Jackson2ObjectMapperBuilderCustomizer customizer() {
        return builder -> builder.simpleDateFormat("yyyy-MM-dd");
    }
}
