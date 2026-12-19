package com.store.checkout;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AdminReportTest extends AbstractIntegrationTest {

    @Test
    void reportReconcilesTotalsQuantitiesCouponsAndNeverMutatesState() {
        // Place 5 orders (Desk Mat qty 1 each = 5 * 25.00 = 125.00)
        for (int i = 0; i < 5; i++) {
            placeOrder(5L, 1);
        }

        // Generate coupon #1 (milestone 5)
        HttpResponse<String> c1Resp = post("/api/admin/coupons/generate", null);
        assertThat(c1Resp.statusCode()).isEqualTo(201);
        String coupon1 = parseJson(c1Resp.body()).get("code").asText();

        // Redeem coupon #1 on 4K Monitor (399.99, discount 40.00, net 359.99)
        UUID cartWithCoupon = createCart();
        addCartItem(cartWithCoupon, 4L, 1);
        assertThat(checkout(cartWithCoupon, "rep-c1", coupon1).statusCode()).isEqualTo(201);

        // Place 4 more orders to hit milestone 10 (Mechanical Keyboard qty 2 each? No, 10 - 6 = 4 orders)
        placeOrder(1L, 1); // 120.00
        placeOrder(1L, 1); // 120.00
        placeOrder(2L, 2); // 91.00
        placeOrder(3L, 1); // 35.00

        // Generate coupon #2 (milestone 10) and leave it AVAILABLE
        HttpResponse<String> c2Resp = post("/api/admin/coupons/generate", null);
        assertThat(c2Resp.statusCode()).isEqualTo(201);

        // Expected totals:
        // gross = 125.00 + 399.99 + 120.00 + 120.00 + 91.00 + 35.00 = 890.99
        // discount = 40.00
        // net = 850.99
        HttpResponse<String> report1Resp = get("/api/admin/report");
        assertThat(report1Resp.statusCode()).isEqualTo(200);
        JsonNode report1 = parseJson(report1Resp.body());

        assertThat(report1.get("totalOrders").asLong()).isEqualTo(10L);
        BigDecimal gross = report1.get("grossRevenue").decimalValue();
        BigDecimal discounts = report1.get("totalDiscountsGranted").decimalValue();
        BigDecimal net = report1.get("netRevenue").decimalValue();

        assertThat(gross).isEqualByComparingTo("890.99");
        assertThat(discounts).isEqualByComparingTo("40.00");
        assertThat(net).isEqualByComparingTo("850.99");
        assertThat(gross.subtract(discounts)).isEqualByComparingTo(net);

        JsonNode products = report1.get("purchasedQuantityByProduct");
        assertThat(products).hasSize(5);
        assertThat(findQty(products, 1L)).isEqualTo(2L);
        assertThat(findQty(products, 2L)).isEqualTo(2L);
        assertThat(findQty(products, 3L)).isEqualTo(1L);
        assertThat(findQty(products, 4L)).isEqualTo(1L);
        assertThat(findQty(products, 5L)).isEqualTo(5L);

        JsonNode coupons = report1.get("coupons");
        assertThat(coupons.get("generated").asLong()).isEqualTo(2L);
        assertThat(coupons.get("available").asLong()).isEqualTo(1L);
        assertThat(coupons.get("redeemed").asLong()).isEqualTo(1L);

        // Repeated call must return identical result without mutating state
        HttpResponse<String> report2Resp = get("/api/admin/report");
        assertThat(report2Resp.statusCode()).isEqualTo(200);
        assertThat(parseJson(report2Resp.body())).isEqualTo(report1);
    }

    private long findQty(JsonNode products, long productId) {
        for (JsonNode node : products) {
            if (node.get("productId").asLong() == productId) {
                return node.get("totalQuantityPurchased").asLong();
            }
        }
        throw new AssertionError("Product not found in report: " + productId);
    }
}
