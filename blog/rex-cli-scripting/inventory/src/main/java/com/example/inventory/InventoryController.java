package com.example.inventory;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class InventoryController {

    private static final Map<String, Integer> STOCK = Map.of("bolt-m6", 120, "rivet-4mm", 0);

    record Stock(String sku, int available) {}

    @GetMapping("/stock/{sku}")
    Stock stock(@PathVariable String sku) {
        return new Stock(sku, STOCK.getOrDefault(sku, 0));
    }
}
