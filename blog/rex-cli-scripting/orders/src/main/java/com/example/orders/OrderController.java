package com.example.orders;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

@RestController
class OrderController {

    record Stock(String sku, int available) {}

    record Decision(String sku, int quantity, boolean accepted) {}

    private final RestClient inventory;

    OrderController(RestClient.Builder builder, @Value("${inventory.base-url}") String baseUrl) {
        this.inventory = builder.baseUrl(baseUrl).build();
    }

    @GetMapping("/orders/check")
    Decision check(@RequestParam String sku, @RequestParam int quantity) {
        Stock stock = inventory.get().uri("/stock/{sku}", sku).retrieve().body(Stock.class);
        return new Decision(sku, quantity, OrderRules.accepts(quantity, stock.available()));
    }
}
