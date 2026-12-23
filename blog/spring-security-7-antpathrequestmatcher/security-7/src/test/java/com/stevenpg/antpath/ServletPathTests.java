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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;
import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.withDefaults;

/** The controller is mapped to /orders/1 and served at /mvc/orders/1. 403 means the rule matched. */
class ServletPathTests {

    static final String SERVLET_PATH = "spring.mvc.servlet.path=/mvc";

    @Test
    void plainStringGetsTheServletPathFromSpringBoot() throws Exception {
        try (ServerProbe server = new ServerProbe(PlainString.class, SERVLET_PATH)) {
            assertThat(server.get("/mvc/orders/1")).isEqualTo("403");
        }
    }

    /** SECURITY RISK: swapping MvcRequestMatcher for this drops the rule. */
    @Test
    void handBuiltMatcherDoesNot() throws Exception {
        try (ServerProbe server = new ServerProbe(HandBuilt.class, SERVLET_PATH)) {
            assertThat(server.get("/mvc/orders/1")).isEqualTo("200");
        }
    }

    @Test
    void basePathFixesIt() throws Exception {
        try (ServerProbe server = new ServerProbe(WithBasePath.class, SERVLET_PATH)) {
            assertThat(server.get("/mvc/orders/1")).isEqualTo("403");
        }
    }

    /** SECURITY RISK: the string becomes /mvc/metrics/**, so the other servlet is open. */
    @Test
    void plainStringForAnotherServletIsSilentlyOpen() throws Exception {
        try (ServerProbe server = new ServerProbe(OtherServlet.class, SERVLET_PATH)) {
            assertThat(server.get("/metrics/x")).isEqualTo("200");
        }
        try (ServerProbe server = new ServerProbe(OtherServletHandBuilt.class, SERVLET_PATH)) {
            assertThat(server.get("/metrics/x")).isEqualTo("403");
        }
    }

    /** SECURITY RISK: Boot adds the prefix again, so the rule is for /mvc/mvc/orders/**. */
    @Test
    void plainStringThatAlreadyHasTheServletPathIsSilentlyOpen() throws Exception {
        try (ServerProbe server = new ServerProbe(PlainStringWithServletPath.class, SERVLET_PATH)) {
            assertThat(server.get("/mvc/orders/1")).isEqualTo("200");
        }
    }

    /** SECURITY RISK: the factory bean knows nothing about the servlet path. */
    @Test
    void factoryBeanDropsTheServletPath() throws Exception {
        try (ServerProbe server = new ServerProbe(PlainStringWithFactoryBean.class, SERVLET_PATH)) {
            assertThat(server.get("/mvc/orders/1")).isEqualTo("200");
        }
    }

    @Test
    void factoryBeanWithBasePath() throws Exception {
        try (ServerProbe server = new ServerProbe(PlainStringWithFactoryBeanAndBasePath.class, SERVLET_PATH)) {
            assertThat(server.get("/mvc/orders/1")).isEqualTo("403");
        }
    }

    @EnableAutoConfiguration
    @Import(Orders.class)
    static class PlainStringWithServletPath {

        @Bean
        SecurityFilterChain chain(HttpSecurity http) {
            http.authorizeHttpRequests((a) -> a.requestMatchers("/mvc/orders/**").denyAll().anyRequest().permitAll());
            return http.build();
        }
    }

    @EnableAutoConfiguration
    @Import(Orders.class)
    static class WithBasePath {

        @Bean
        SecurityFilterChain chain(HttpSecurity http) {
            http.authorizeHttpRequests((a) -> a.requestMatchers(withDefaults().basePath("/mvc").matcher("/orders/**"))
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
        SecurityFilterChain chain(HttpSecurity http) {
            http.authorizeHttpRequests((a) -> a.requestMatchers("/orders/**").denyAll().anyRequest().permitAll());
            return http.build();
        }
    }

    @EnableAutoConfiguration
    @Import(Orders.class)
    static class HandBuilt {

        @Bean
        SecurityFilterChain chain(HttpSecurity http) {
            http.authorizeHttpRequests((a) -> a.requestMatchers(pathPattern("/orders/**"))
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
        SecurityFilterChain chain(HttpSecurity http) {
            http.authorizeHttpRequests((a) -> a.requestMatchers("/metrics/**").denyAll().anyRequest().permitAll());
            return http.build();
        }
    }

    @EnableAutoConfiguration
    static class OtherServletHandBuilt {

        @Bean
        ServletRegistrationBean<MetricsServlet> metrics() {
            return new ServletRegistrationBean<>(new MetricsServlet(), "/metrics/*");
        }

        @Bean
        SecurityFilterChain chain(HttpSecurity http) {
            http.authorizeHttpRequests((a) -> a.requestMatchers(pathPattern("/metrics/**")).denyAll().anyRequest().permitAll());
            return http.build();
        }
    }

    static class PlainStringWithFactoryBean extends PlainString {

        @Bean
        PathPatternRequestMatcherBuilderFactoryBean requestMatcherBuilder() {
            return new PathPatternRequestMatcherBuilderFactoryBean();
        }
    }

    static class PlainStringWithFactoryBeanAndBasePath extends PlainString {

        @Bean
        PathPatternRequestMatcherBuilderFactoryBean requestMatcherBuilder() {
            PathPatternRequestMatcherBuilderFactoryBean builder = new PathPatternRequestMatcherBuilderFactoryBean();
            builder.setBasePath("/mvc");
            return builder;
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
