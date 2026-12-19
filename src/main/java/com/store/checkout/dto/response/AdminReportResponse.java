package com.store.checkout.dto.response;

import java.math.BigDecimal;
import java.util.List;

public record AdminReportResponse(
        long totalOrders,
        BigDecimal grossRevenue,
        BigDecimal totalDiscountsGranted,
        BigDecimal netRevenue,
        List<ProductQuantityReport> purchasedQuantityByProduct,
        CouponSummary coupons
) {
    public record ProductQuantityReport(
            Long productId,
            String productName,
            long totalQuantityPurchased
    ) {
    }

    public record CouponSummary(
            long generated,
            long available,
            long redeemed
    ) {
    }
}
