package com.store.checkout.dto.response;

import com.store.checkout.entity.CartStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CartResponse(
        UUID id,
        CartStatus status,
        List<CartItemResponse> items,
        BigDecimal subtotal,
        Instant createdAt,
        Instant updatedAt
) {
    public record CartItemResponse(
            Long productId,
            String productName,
            BigDecimal unitPrice,
            Integer quantity,
            BigDecimal lineTotal
    ) {
    }
}
