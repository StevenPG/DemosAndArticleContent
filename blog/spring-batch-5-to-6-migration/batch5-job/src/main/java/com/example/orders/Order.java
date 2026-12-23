package com.example.orders;

import java.math.BigDecimal;

public record Order(long orderId, String customer, BigDecimal amount) {
}
