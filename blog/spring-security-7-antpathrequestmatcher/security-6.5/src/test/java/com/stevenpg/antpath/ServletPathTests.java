package com.stevenpg.antpath;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.web.PathPatternRequestMatcherBuilderFactoryBean;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.MvcRequestMatcher;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.handler.HandlerMappingIntrospector;

import static org.assertj.core.api.Assertions.assertThat;

/** The controller is mapped to /orders/1 and served at /mvc/orders/1. 403 means the rule matched. */
class ServletPathTests {

    static final String SERVLET_PATH = "spring.mvc.servlet.path=/mvc";

    @Test
    void mvcRequestMatcherIgnoresTheServletPath() throws Exception {
        try (ServerProbe server = new ServerProbe(MvcMatcher.class, SERVLET_PATH)) {
            assertThat(server.get("/mvc/orders/1")).isEqualTo("403");
        }
    }

    @Test
    void plainStringIgnoresTheServletPath() throws Exception {
        try (ServerProbe server = new ServerProbe(PlainString.class, SERVLET_PATH)) {
            assertThat(server.get("/mvc/orders/1")).isEqualTo("403");
        }
    }

    @Test
    void antPathRequestMatcherNeedsTheServletPath() throws Exception {
        try (ServerProbe server = new ServerProbe(AntMatcher.class, SERVLET_PATH)) {
            assertThat(server.get("/mvc/orders/1")).isEqualTo("200");
        }
    }

    @Test
    void plainStringForAnotherServletFailsLoudly() throws Exception {
        try (ServerProbe server = new ServerProbe(OtherServlet.class, SERVLET_PATH)) {
            assertThat(server.get("/metrics/x")).isEqualTo("500");
        }
    }

    @Test
    void preparingOn65NeedsABasePath() throws Exception {
        try (ServerProbe server = new ServerProbe(PlainStringWithBuilder.class, SERVLET_PATH)) {
            assertThat(server.get("/mvc/orders/1")).isEqualTo("403");
        }
    }

    /** SECURITY RISK: the factory bean knows nothing about the servlet path. */
    @Test
    void factoryBeanDropsTheServletPath() throws Exception {
        try (ServerProbe server = new ServerProbe(PlainStringWithFactoryBean.class, SERVLET_PATH)) {
            assertThat(server.get("/mvc/orders/1")).isEqualTo("200");
        }
    }

    @EnableAutoConfiguration
    @Import(Orders.class)
    static class MvcMatcher {

        @Bean
        SecurityFilterChain chain(HttpSecurity http, HandlerMappingIntrospector introspector) throws Exception {
            http.authorizeHttpRequests((a) -> a.requestMatchers(new MvcRequestMatcher(introspector, "/orders/**"))
                .denyAll()
                .anyRequest()
                .permitAll());
            return http.build();
        }
    }

    @EnableAutoConfiguration
    @Import(Orders.class)
    static class PlainString {

        @Bean
        SecurityFilterChain chain(HttpSecurity http) throws Exception {
            http.authorizeHttpRequests((a) -> a.requestMatchers("/orders/**").denyAll().anyRequest().permitAll());
            return http.build();
        }
    }

    static class PlainStringWithBuilder extends PlainString {

        @Bean
        PathPatternRequestMatcher.Builder requestMatcherBuilder() {
            return PathPatternRequestMatcher.withDefaults().basePath("/mvc");
        }
    }

    @EnableAutoConfiguration
    @Import(Orders.class)
    static class AntMatcher {

        @Bean
        SecurityFilterChain chain(HttpSecurity http) throws Exception {
            http.authorizeHttpRequests((a) -> a.requestMatchers(new AntPathRequestMatcher("/orders/**"))
                .denyAll()
                .anyRequest()
                .permitAll());
            return http.build();
        }
    }

    @EnableAutoConfiguration
    static class OtherServlet {

        @Bean
        ServletRegistrationBean<MetricsServlet> metrics() {
            return new ServletRegistrationBean<>(new MetricsServlet(), "/metrics/*");
        }

        @Bean
        SecurityFilterChain chain(HttpSecurity http) throws Exception {
            http.authorizeHttpRequests((a) -> a.requestMatchers("/metrics/**").denyAll().anyRequest().permitAll());
            return http.build();
        }
    }

    static class PlainStringWithFactoryBean extends PlainString {

        @Bean
        PathPatternRequestMatcherBuilderFactoryBean requestMatcherBuilder() {
            return new PathPatternRequestMatcherBuilderFactoryBean();
        }
    }

    static class MetricsServlet extends HttpServlet {

        @Override
        protected void doGet(HttpServletRequest request, HttpServletResponse response) {
            response.setStatus(200);
        }
    }

    @RestController
    static class Orders {

        @GetMapping("/orders/1")
        String order() {
            return "order";
        }
    }
}
