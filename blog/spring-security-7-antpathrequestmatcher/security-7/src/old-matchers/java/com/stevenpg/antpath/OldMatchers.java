package com.stevenpg.antpath;

import org.springframework.security.web.servlet.util.matcher.MvcRequestMatcher;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.servlet.handler.HandlerMappingIntrospector;

/** Deliberately broken. Only compiled with -Pold-matchers, to show the real compiler errors. */
class OldMatchers {

    RequestMatcher ant = new AntPathRequestMatcher("/admin/**");

    RequestMatcher mvc(HandlerMappingIntrospector introspector) {
        return new MvcRequestMatcher(introspector, "/admin/**");
    }
}
