package com.stevenpg.jacksonerrors;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DemoController {

    @GetMapping("/customer")
    Customer customer() {
        return new Customer("Ada", null);
    }

    @GetMapping("/dates")
    Dates dates() {
        return Dates.sample();
    }

    @GetMapping("/ticket")
    Ticket ticket() {
        return new Ticket();
    }

    @PostMapping("/lines")
    OrderLine line(@RequestBody OrderLine line) {
        return line;
    }
}
