package com.store.checkout;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CouponMilestoneTest extends AbstractIntegrationTest {

    @Test
    void milestoneGenerationRoundingAndRollbackOnFailedCheckout() {
        // Before 5th order -> 409 NO_ELIGIBLE_MILESTONE
        HttpResponse<String> before = post("/api/admin/coupons/generate", null);
        assertThat(before.statusCode()).isEqualTo(409);
        assertThat(parseJson(before.body()).get("code").asText()).isEqualTo("NO_ELIGIBLE_MILESTONE");

        // Place 4 orders -> still not eligible
        for (int i = 0; i < 4; i++) {
            placeOrder(5L, 1); // Desk Mat
        }
        HttpResponse<String> atFour = post("/api/admin/coupons/generate", null);
        assertThat(atFour.statusCode()).isEqualTo(409);

        // Place 5th order -> eligible for milestone 5
        placeOrder(5L, 1);
        HttpResponse<String> generated = post("/api/admin/coupons/generate", null);
        assertThat(generated.statusCode()).isEqualTo(201);
        JsonNode couponJson = parseJson(generated.body());
        String couponCode = couponJson.get("code").asText();
        assertThat(couponCode).startsWith("REWARD-");
        assertThat(couponJson.get("milestoneOrderNumber").asInt()).isEqualTo(5);
        assertThat(couponJson.get("discountPercent").decimalValue()).isEqualByComparingTo("10.00");
        assertThat(couponJson.get("status").asText()).isEqualTo("AVAILABLE");

        // Duplicate generate -> 409
        HttpResponse<String> dup = post("/api/admin/coupons/generate", null);
        assertThat(dup.statusCode()).isEqualTo(409);
        assertThat(parseJson(dup.body()).get("code").asText()).isEqualTo("NO_ELIGIBLE_MILESTONE");

        // Failed checkout (insufficient stock for 4K Monitor: requesting 3 when stock is 2) rolls back & keeps coupon AVAILABLE
        UUID failingCart = createCart();
        addCartItem(failingCart, 4L, 3);
        HttpResponse<String> failedCheckout = checkout(failingCart, "idem-fail-stock", couponCode);
        assertThat(failedCheckout.statusCode()).isEqualTo(409);
        assertThat(parseJson(failedCheckout.body()).get("code").asText()).isEqualTo("INSUFFICIENT_INVENTORY");
        assertThat(getProductStock(4L)).isEqualTo(2);

        String couponStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM coupons WHERE code = ?",
                String.class,
                couponCode
        );
        assertThat(couponStatus).isEqualTo("AVAILABLE");

        // Valid checkout on 4K Monitor ($399.99) with 10% coupon:
        // discount = 399.99 * 0.10 = 39.999 -> HALF_UP = 40.00; finalTotal = 359.99
        UUID validCart = createCart();
        addCartItem(validCart, 4L, 1);
        HttpResponse<String> success = checkout(validCart, "idem-discount-ok", couponCode.toLowerCase());
        assertThat(success.statusCode()).isEqualTo(201);
        JsonNode orderJson = parseJson(success.body());
        assertThat(orderJson.get("subtotal").decimalValue()).isEqualByComparingTo("399.99");
        assertThat(orderJson.get("discountAmount").decimalValue()).isEqualByComparingTo("40.00");
        assertThat(orderJson.get("finalTotal").decimalValue()).isEqualByComparingTo("359.99");
        assertThat(orderJson.get("couponCode").asText()).isEqualTo(couponCode);

        String redeemedStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM coupons WHERE code = ?",
                String.class,
                couponCode
        );
        assertThat(redeemedStatus).isEqualTo("REDEEMED");
    }
}
