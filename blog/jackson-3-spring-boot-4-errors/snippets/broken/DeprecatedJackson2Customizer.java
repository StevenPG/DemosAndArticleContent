import org.springframework.boot.jackson2.autoconfigure.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;

class DeprecatedJackson2Customizer {
    @Bean
    Jackson2ObjectMapperBuilderCustomizer customizer() {
        return builder -> builder.simpleDateFormat("yyyy-MM-dd");
    }
}
