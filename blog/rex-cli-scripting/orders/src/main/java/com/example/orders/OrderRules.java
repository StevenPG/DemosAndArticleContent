package com.example.orders;

/** Decides whether an order can ship from the stock on hand. */
final class OrderRules {

    private OrderRules() {}

    static boolean accepts(int quantity, int available) {
        return quantity > 0 && quantity <= available;
    }
}
