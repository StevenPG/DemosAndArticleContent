package com.stevenpg.antpath;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.MvcRequestMatcher;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.web.servlet.handler.HandlerMappingIntrospector;

import static org.springframework.security.web.util.matcher.AntPathRequestMatcher.antMatcher;

/** Before: compiles on Security 6.5 with deprecation warnings, does not compile on Security 7. */
@Configuration
class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, HandlerMappingIntrospector introspector)
            throws Exception {
        http
            .authorizeHttpRequests((authorize) -> authorize
                .requestMatchers(new AntPathRequestMatcher("/public/**")).permitAll()
                .requestMatchers(new AntPathRequestMatcher("/webhooks/**")).permitAll()
                .requestMatchers(antMatcher(HttpMethod.GET, "/orders/**")).hasRole("USER")
                .requestMatchers(new AntPathRequestMatcher("/orders/**", "POST")).hasRole("ADMIN")
                .requestMatchers(new MvcRequestMatcher(introspector, "/reports/{id}")).hasRole("ADMIN")
                .anyRequest().authenticated())
            .csrf((csrf) -> csrf.ignoringRequestMatchers(new AntPathRequestMatcher("/webhooks/**")))
            .formLogin(Customizer.withDefaults())
            .logout((logout) -> logout.logoutRequestMatcher(new AntPathRequestMatcher("/logout")));
        return http.build();
    }
}
