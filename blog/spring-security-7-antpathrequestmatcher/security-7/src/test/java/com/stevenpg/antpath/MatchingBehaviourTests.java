package com.stevenpg.antpath;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.web.PathPatternRequestMatcherBuilderFactoryBean;
import org.springframework.security.web.util.matcher.RegexRequestMatcher;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.util.pattern.PathPatternParser;

import static com.stevenpg.antpath.Probe.deny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;
import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.withPathPatternParser;

/**
 * Every rule here denies what it matches and permits the rest. DENIED means the matcher
 * matched. REACHED means the request got past security to the controller.
 */
class MatchingBehaviourTests {

    /** The same table is in the Security 6.5 module, with the same results. */
    @ParameterizedTest
    @CsvSource({
            "/admin,        /admin,           DENIED",
            "/admin,        /admin/,          REACHED",
            "/admin/,       /admin,           REACHED",
            "/admin/,       /admin/,          DENIED",
            "/admin/**,     /admin,           DENIED",
            "/admin/**,     /admin/,          DENIED",
            "/admin/**,     /admin/users/1,   DENIED",
            "/admin/*,      /admin,           REACHED",
            "/admin/*,      /admin/,          DENIED",
            "/admin/*,      /admin/users,     DENIED",
            "/admin/*,      /admin/users/,    REACHED",
            "/users/{id},   /users/1,         DENIED",
            "/users/{id},   /users/1/,        REACHED",
            "/admin/**,     /ADMIN/users,     REACHED",
            "/api/*/admin,  /api/v1/admin,    DENIED",
            "/**/*.css,     /a/b/site.css,    DENIED",
            "/**/admin,     /a/b/admin,       DENIED",
            "/admin**,      /admin/users,     REACHED",
    })
    void sameBeforeAndAfter(String pattern, String path, String expected) {
        assertThat(deny((a) -> a.requestMatchers(pathPattern(pattern)).denyAll()).get(path))
            .isEqualTo(expected);
        assertThat(deny((a) -> a.requestMatchers(pattern).denyAll()).get(path)).isEqualTo(expected);
    }

    @Test
    void methodRules() {
        Probe rule = deny((a) -> a.requestMatchers(pathPattern(HttpMethod.POST, "/orders/**")).denyAll());
        assertThat(rule.send(HttpMethod.POST, "/orders/1", "")).isEqualTo("DENIED");
        assertThat(rule.send(HttpMethod.GET, "/orders/1", "")).isEqualTo("REACHED");
    }

    @Test
    void doubleWildcardInTheMiddleFailsAtStartup() {
        String expected = "STARTUP FAILURE: PatternParseException: "
                + "{*...} or ** pattern elements should be placed at the start or end of the pattern";
        assertThat(deny((a) -> a.requestMatchers(pathPattern("/api/**/admin")).denyAll()).get("/other"))
            .isEqualTo(expected);
        assertThat(deny((a) -> a.requestMatchers("/api/**/admin").denyAll()).get("/other")).isEqualTo(expected);
        assertThat(deny((a) -> a.requestMatchers("/**/admin/**").denyAll()).get("/other")).isEqualTo(
                "STARTUP FAILURE: PatternParseException: Multiple {*...} or ** pattern elements are not allowed");
    }

    @Test
    void missingLeadingSlashFailsAtStartup() {
        String expected = "STARTUP FAILURE: IllegalArgumentException: pattern must start with a /";
        assertThat(deny((a) -> a.requestMatchers(pathPattern("admin/**")).denyAll()).get("/other")).isEqualTo(expected);
        assertThat(deny((a) -> a.requestMatchers("admin/**").denyAll()).get("/other")).isEqualTo(expected);
    }

    /** SECURITY RISK: the obvious replacement for a case-insensitive matcher is case-sensitive. */
    @Test
    void caseInsensitiveMatcherNeedsItsOwnParser() {
        assertThat(deny((a) -> a.requestMatchers(pathPattern("/admin/**")).denyAll()).get("/ADMIN/users"))
            .isEqualTo("REACHED");

        PathPatternParser parser = new PathPatternParser();
        parser.setCaseSensitive(false);
        assertThat(deny((a) -> a.requestMatchers(withPathPatternParser(parser).matcher("/admin/**")).denyAll())
            .get("/ADMIN/users")).isEqualTo("DENIED");
    }

    /** SECURITY RISK: with Spring Boot, a plain string no longer follows a case-insensitive MVC setup. */
    @Test
    void plainStringDoesNotFollowCaseInsensitiveMvc() {
        assertThat(deny((a) -> a.requestMatchers("/admin/**").denyAll()).with(CaseInsensitiveMvc.class)
            .get("/ADMIN/users")).isEqualTo("REACHED");
        assertThat(deny((a) -> a.requestMatchers("/admin/**").denyAll())
            .with(CaseInsensitiveMvc.class, UseTheMvcParser.class)
            .get("/ADMIN/users")).isEqualTo("DENIED");
    }

    /** SECURITY RISK: the regex must match the whole URL, query string included. */
    @Test
    void regexMustMatchTheWholeUrl() {
        assertThat(deny((a) -> a.requestMatchers(RegexRequestMatcher.regexMatcher("\\.jsp$")).denyAll())
            .get("/a/b.jsp")).isEqualTo("REACHED");
        assertThat(deny((a) -> a.requestMatchers("/**/*.jsp").denyAll()).get("/a/b.jsp")).isEqualTo("DENIED");
    }

    static class CaseInsensitiveMvc implements WebMvcConfigurer {

        @Override
        public void configurePathMatch(PathMatchConfigurer configurer) {
            PathPatternParser parser = new PathPatternParser();
            parser.setCaseSensitive(false);
            configurer.setPatternParser(parser);
        }
    }

    static class UseTheMvcParser {

        @Bean
        PathPatternRequestMatcherBuilderFactoryBean requestMatcherBuilder() {
            return new PathPatternRequestMatcherBuilderFactoryBean();
        }
    }
}
