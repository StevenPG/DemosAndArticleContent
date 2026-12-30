package com.example.orders;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OrderRulesTest {

    @Test
    void acceptsAnOrderForExactlyTheStockOnHand() {
        assertThat(OrderRules.accepts(5, 5)).isTrue();
    }

    @Test
    void rejectsMoreThanTheStockOnHand() {
        assertThat(OrderRules.accepts(6, 5)).isFalse();
    }
}
