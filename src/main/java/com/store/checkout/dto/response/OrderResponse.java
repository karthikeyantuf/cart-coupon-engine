package com.store.checkout.dto.response;

import com.store.checkout.entity.OrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderResponse(
        UUID id,
        Long orderNumber,
        UUID cartId,
        OrderStatus status,
        List<OrderItemResponse> items,
        BigDecimal subtotal,
        BigDecimal discountAmount,
        BigDecimal finalTotal,
        String couponCode,
        Instant createdAt
) {
    public record OrderItemResponse(
            Long productId,
            String productNameSnapshot,
            BigDecimal unitPriceSnapshot,
            Integer quantity,
            BigDecimal lineTotal
    ) {
    }
}
