package com.store.checkout.dto.response;

import com.store.checkout.entity.CouponStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CouponResponse(
        Long id,
        String code,
        BigDecimal discountPercent,
        Integer milestoneOrderNumber,
        CouponStatus status,
        UUID redeemedOrderId,
        Instant createdAt,
        Instant redeemedAt
) {
}
