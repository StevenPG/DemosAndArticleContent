package com.example.orders;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class OrdersApplication {

    public static void main(String[] args) {
        // Exit with the job's status, the way a scheduler would run it.
        System.exit(SpringApplication.exit(SpringApplication.run(OrdersApplication.class, args)));
    }
}
