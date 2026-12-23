package com.stevenpg.antpath;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class DemoController {

    @GetMapping("/public/info")
    String info() {
        return "public";
    }

    @GetMapping("/orders/{id}")
    String order(@PathVariable String id) {
        return "order " + id;
    }

    @PostMapping("/orders")
    String createOrder() {
        return "created";
    }

    @GetMapping("/reports/{id}")
    String report(@PathVariable String id) {
        return "report " + id;
    }

    @PostMapping("/webhooks/stripe")
    String webhook() {
        return "received";
    }
}
