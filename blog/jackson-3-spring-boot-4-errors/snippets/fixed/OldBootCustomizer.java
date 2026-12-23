import java.text.SimpleDateFormat;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;

class OldBootCustomizer {
    @Bean
    JsonMapperBuilderCustomizer customizer() {
        return builder -> builder.defaultDateFormat(new SimpleDateFormat("yyyy-MM-dd"));
    }
}
