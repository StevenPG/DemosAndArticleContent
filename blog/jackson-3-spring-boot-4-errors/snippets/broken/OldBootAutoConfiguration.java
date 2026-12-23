import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.jackson.JsonComponent;

@SpringBootApplication(exclude = JacksonAutoConfiguration.class)
class OldBootAutoConfiguration {
}
