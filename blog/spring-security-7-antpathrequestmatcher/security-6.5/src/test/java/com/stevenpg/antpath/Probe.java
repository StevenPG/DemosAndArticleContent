package com.stevenpg.antpath;

import java.util.function.Consumer;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Starts the application with one rule, "deny whatever this matcher matches, permit the
 * rest", and reports what happened to a request.
 */
final class Probe {

    interface Rules extends
            Consumer<AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry> {
    }

    private final Rules rules;

    private WebApplicationContextRunner runner = new WebApplicationContextRunner()
        .withUserConfiguration(App.class);

    private Probe(Rules rules) {
        this.rules = rules;
    }

    static Probe deny(Rules rules) {
        return new Probe(rules);
    }

    Probe with(Class<?>... config) {
        this.runner = this.runner.withUserConfiguration(config);
        return this;
    }

    Probe property(String property) {
        this.runner = this.runner.withPropertyValues(property);
        return this;
    }

    String get(String path) {
        return send(HttpMethod.GET, path, "");
    }

    String send(HttpMethod method, String path, String servletPath) {
        String[] result = new String[1];
        this.runner.withBean(Rules.class, () -> this.rules).run((context) -> {
            if (context.getStartupFailure() != null) {
                Throwable root = context.getStartupFailure();
                while (root.getCause() != null) {
                    root = root.getCause();
                }
                result[0] = "STARTUP FAILURE: " + root.getClass().getSimpleName() + ": " + root.getMessage();
                return;
            }
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context.getSourceApplicationContext())
                .apply(springSecurity())
                .build();
            MockHttpServletRequestBuilder request = request(method, path).servletPath(servletPath);
            try {
                int status = mvc.perform(request).andReturn().getResponse().getStatus();
                result[0] = (status == 403) ? "DENIED" : (status == 200) ? "REACHED" : "HTTP " + status;
            }
            catch (Exception ex) {
                Throwable root = ex;
                while (root.getCause() != null) {
                    root = root.getCause();
                }
                result[0] = "REQUEST FAILURE: " + root.getClass().getSimpleName() + ": " + root.getMessage();
            }
        });
        return result[0];
    }

    /** Not a @Configuration class, so the main application does not pick it up by scanning. */
    @EnableAutoConfiguration
    static class App {

        @Bean
        SecurityFilterChain chain(HttpSecurity http, Rules rules) throws Exception {
            http.csrf((csrf) -> csrf.disable()).authorizeHttpRequests((authorize) -> {
                rules.accept(authorize);
                authorize.anyRequest().permitAll();
            });
            return http.build();
        }

        @Bean
        CatchAllController controller() {
            return new CatchAllController();
        }
    }

    @RestController
    static class CatchAllController {

        @RequestMapping("/{*path}")
        String any() {
            return "reached";
        }
    }
}
