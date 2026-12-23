package com.stevenpg.antpath;

import org.junit.jupiter.api.Test;

import org.springframework.http.HttpMethod;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.security.web.authentication.switchuser.SwitchUserFilter;
import org.springframework.web.util.pattern.PatternParseException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;

/** On 7 the same String setters still exist, but build a PathPatternRequestMatcher. */
class UrlSetterTests {

    static final String ANT_ONLY = "/a/**/b";

    private final LogoutFilter logout = new LogoutFilter("/", (request, response, authentication) -> {
    });

    @Test
    void stringSettersStillExist() {
        assertThatCode(() -> {
            new UsernamePasswordAuthenticationFilter().setFilterProcessesUrl("/my/login");
            new SwitchUserFilter().setExitUserUrl("/exit");
            new SwitchUserFilter().setSwitchUserUrl("/switch");
            this.logout.setFilterProcessesUrl("/my/logout");
        }).doesNotThrowAnyException();
    }

    @Test
    void stringSettersNowParsePathPatterns() {
        assertThatThrownBy(() -> new UsernamePasswordAuthenticationFilter().setFilterProcessesUrl(ANT_ONLY))
            .isInstanceOf(PatternParseException.class);
        assertThatThrownBy(() -> new SwitchUserFilter().setExitUserUrl(ANT_ONLY))
            .isInstanceOf(PatternParseException.class);
        assertThatThrownBy(() -> new SwitchUserFilter().setSwitchUserUrl(ANT_ONLY))
            .isInstanceOf(PatternParseException.class);
        assertThatThrownBy(() -> this.logout.setFilterProcessesUrl(ANT_ONLY)).isInstanceOf(PatternParseException.class);
    }

    @Test
    void matcherSetters() {
        new UsernamePasswordAuthenticationFilter()
            .setRequiresAuthenticationRequestMatcher(pathPattern(HttpMethod.POST, "/my/login"));
        new SwitchUserFilter().setExitUserMatcher(pathPattern(HttpMethod.POST, "/exit"));
        new SwitchUserFilter().setSwitchUserMatcher(pathPattern(HttpMethod.POST, "/switch"));
        this.logout.setLogoutRequestMatcher(pathPattern("/my/logout"));
    }
}
