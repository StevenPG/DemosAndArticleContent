package com.stevenpg.antpath;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The same file in both modules. It passes against the old matchers on Security 6.5 and
 * against the replacements on Security 7, so the migrated config secures the same requests.
 */
@SpringBootTest
class SecurityConfigTests {

    @Autowired
    WebApplicationContext context;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        this.mvc = MockMvcBuilders.webAppContextSetup(this.context).apply(springSecurity()).build();
    }

    @Test
    void publicPathsAreOpen() throws Exception {
        this.mvc.perform(get("/public/info")).andExpect(status().isOk());
    }

    @Test
    void everythingElseNeedsALogin() throws Exception {
        this.mvc.perform(get("/orders/1")).andExpect(status().is3xxRedirection());
    }

    @Test
    void theMethodIsPartOfTheRule() throws Exception {
        this.mvc.perform(get("/orders/1").with(user("u").roles("USER"))).andExpect(status().isOk());
        this.mvc.perform(post("/orders").with(user("u").roles("USER")).with(csrf())).andExpect(status().isForbidden());
        this.mvc.perform(post("/orders").with(user("a").roles("ADMIN")).with(csrf())).andExpect(status().isOk());
    }

    @Test
    void theFormerMvcRequestMatcherRuleStillApplies() throws Exception {
        this.mvc.perform(get("/reports/7").with(user("u").roles("USER"))).andExpect(status().isForbidden());
        this.mvc.perform(get("/reports/7").with(user("a").roles("ADMIN"))).andExpect(status().isOk());
    }

    @Test
    void csrfIsIgnoredOnlyForWebhooks() throws Exception {
        this.mvc.perform(post("/webhooks/stripe")).andExpect(status().isOk());
        this.mvc.perform(post("/orders").with(user("a").roles("ADMIN"))).andExpect(status().isForbidden());
    }

    @Test
    void logoutAcceptsGet() throws Exception {
        this.mvc.perform(get("/logout").with(user("u"))).andExpect(redirectedUrl("/login?logout"));
    }
}
