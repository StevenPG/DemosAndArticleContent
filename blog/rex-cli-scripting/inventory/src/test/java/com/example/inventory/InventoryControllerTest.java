package com.example.inventory;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class InventoryControllerTest {

    @Autowired
    MockMvc mvc;

    @Test
    void knownSkuHasStock() throws Exception {
        mvc.perform(get("/stock/bolt-m6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(120));
    }

    @Test
    void unknownSkuHasNone() throws Exception {
        mvc.perform(get("/stock/nope")).andExpect(jsonPath("$.available").value(0));
    }
}
