package hu.flowwolf.orderservice.dto;

import hu.flowwolf.orderservice.entity.OrderStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record OrderResponse(
        Long id,
        String customerEmail,
        OrderStatus status,
        BigDecimal totalAmount,
        LocalDateTime createdAt,
        List<Item> items
) {
    public record Item(Long productId, String productName, Integer quantity, BigDecimal unitPrice) {
    }
}
