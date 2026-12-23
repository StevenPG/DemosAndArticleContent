package com.stevenpg.antpath;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;

/** After: plain strings wherever the DSL accepts them, a matcher object only for logout. */
@Configuration
class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) {
        http
            .authorizeHttpRequests((authorize) -> authorize
                .requestMatchers("/public/**", "/webhooks/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/orders/**").hasRole("USER")
                .requestMatchers(HttpMethod.POST, "/orders/**").hasRole("ADMIN")
                .requestMatchers("/reports/{id}").hasRole("ADMIN")
                .anyRequest().authenticated())
            .csrf((csrf) -> csrf.ignoringRequestMatchers("/webhooks/**"))
            .formLogin(Customizer.withDefaults())
            .logout((logout) -> logout.logoutRequestMatcher(pathPattern("/logout")));
        return http.build();
    }
}
