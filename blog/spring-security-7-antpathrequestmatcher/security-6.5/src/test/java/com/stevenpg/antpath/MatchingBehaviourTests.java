package com.stevenpg.antpath;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.web.PathPatternRequestMatcherBuilderFactoryBean;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RegexRequestMatcher;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.util.pattern.PathPatternParser;

import static com.stevenpg.antpath.Probe.deny;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every rule here denies what it matches and permits the rest. DENIED means the matcher
 * matched. REACHED means the request got past security to the controller.
 */
class MatchingBehaviourTests {

    /** The same table is in the Security 7 module, with the same results. */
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
        assertThat(deny((a) -> a.requestMatchers(new AntPathRequestMatcher(pattern)).denyAll()).get(path))
            .isEqualTo(expected);
        assertThat(deny((a) -> a.requestMatchers(pattern).denyAll()).get(path)).isEqualTo(expected);
    }

    @Test
    void methodRules() {
        Probe rule = deny((a) -> a.requestMatchers(new AntPathRequestMatcher("/orders/**", "POST")).denyAll());
        assertThat(rule.send(HttpMethod.POST, "/orders/1", "")).isEqualTo("DENIED");
        assertThat(rule.send(HttpMethod.GET, "/orders/1", "")).isEqualTo("REACHED");
    }

    @Test
    void doubleWildcardInTheMiddle() {
        // An explicit AntPathRequestMatcher accepts it
        assertThat(deny((a) -> a.requestMatchers(new AntPathRequestMatcher("/api/**/admin")).denyAll())
            .get("/api/v1/x/admin")).isEqualTo("DENIED");
        // A plain string starts, then fails on the first request, whatever its path
        assertThat(deny((a) -> a.requestMatchers("/api/**/admin").denyAll()).get("/other"))
            .startsWith("REQUEST FAILURE: PatternParseException");
        // Two of them: same story
        assertThat(deny((a) -> a.requestMatchers(new AntPathRequestMatcher("/**/admin/**")).denyAll())
            .get("/a/admin/b")).isEqualTo("DENIED");
    }

    @Test
    void missingLeadingSlash() {
        // The dangerous one: accepted, and never matches
        assertThat(deny((a) -> a.requestMatchers(new AntPathRequestMatcher("admin/**")).denyAll())
            .get("/admin/users")).isEqualTo("REACHED");
        // The plain string was repaired for you
        assertThat(deny((a) -> a.requestMatchers("admin/**").denyAll()).get("/admin/users")).isEqualTo("DENIED");
    }

    @Test
    void caseInsensitiveMatcher() {
        assertThat(deny((a) -> a.requestMatchers(new AntPathRequestMatcher("/admin/**", null, false)).denyAll())
            .get("/ADMIN/users")).isEqualTo("DENIED");
    }

    @Test
    void plainStringFollowsCaseInsensitiveMvc() {
        assertThat(deny((a) -> a.requestMatchers("/admin/**").denyAll()).with(CaseInsensitiveMvc.class)
            .get("/ADMIN/users")).isEqualTo("DENIED");
    }

    @Test
    void preparingOn65FindsBadPatternsAtStartup() {
        assertThat(deny((a) -> a.requestMatchers("/api/**/admin").denyAll()).with(PathPatternsEverywhere.class)
            .get("/other")).startsWith("STARTUP FAILURE: PatternParseException");
        assertThat(deny((a) -> a.requestMatchers("admin/**").denyAll()).with(PathPatternsEverywhere.class)
            .get("/other")).isEqualTo("STARTUP FAILURE: IllegalArgumentException: pattern must start with a /");
        assertThat(deny((a) -> a.requestMatchers("/admin/**").denyAll()).with(PathPatternsEverywhere.class)
            .get("/admin/users")).isEqualTo("DENIED");
    }

    @Test
    void regexMustMatchTheWholeUrl() {
        assertThat(deny((a) -> a.requestMatchers(RegexRequestMatcher.regexMatcher("\\.jsp$")).denyAll())
            .get("/a/b.jsp")).isEqualTo("REACHED");
    }

    static class CaseInsensitiveMvc implements WebMvcConfigurer {

        @Override
        public void configurePathMatch(PathMatchConfigurer configurer) {
            PathPatternParser parser = new PathPatternParser();
            parser.setCaseSensitive(false);
            configurer.setPatternParser(parser);
        }
    }

    static class PathPatternsEverywhere {

        @Bean
        PathPatternRequestMatcherBuilderFactoryBean requestMatcherBuilder() {
            return new PathPatternRequestMatcherBuilderFactoryBean();
        }
    }
}
