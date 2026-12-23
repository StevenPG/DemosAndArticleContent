package com.stevenpg.antpath;

import org.junit.jupiter.api.Test;

import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.security.web.authentication.switchuser.SwitchUserFilter;
import org.springframework.web.util.pattern.PatternParseException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** On 6.5 most String setters build an AntPathRequestMatcher, so a mid-pattern ** is accepted. */
class UrlSetterTests {

    static final String ANT_ONLY = "/a/**/b";

    @Test
    void stringSettersUseAntPatterns() {
        assertThatCode(() -> new UsernamePasswordAuthenticationFilter().setFilterProcessesUrl(ANT_ONLY))
            .doesNotThrowAnyException();
        assertThatCode(() -> new SwitchUserFilter().setExitUserUrl(ANT_ONLY)).doesNotThrowAnyException();
        assertThatCode(() -> new SwitchUserFilter().setSwitchUserUrl(ANT_ONLY)).doesNotThrowAnyException();
    }

    @Test
    void logoutFilterAlreadyParsesPathPatterns() {
        LogoutFilter logout = new LogoutFilter("/", (request, response, authentication) -> {
        });
        assertThatThrownBy(() -> logout.setFilterProcessesUrl(ANT_ONLY)).isInstanceOf(PatternParseException.class);
    }
}
