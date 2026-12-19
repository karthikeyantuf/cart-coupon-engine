package com.store.checkout;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CheckoutIntegrationTest extends AbstractIntegrationTest {

    @Test
    void cartCrudAndValidationWorkEndToEnd() {
        HttpResponse<String> productsResp = get("/api/products");
        assertThat(productsResp.statusCode()).isEqualTo(200);
        assertThat(parseJson(productsResp.body())).hasSize(5);

        UUID cartId = createCart();

        // Negative and zero quantities rejected with 400
        HttpResponse<String> zeroQty = addCartItem(cartId, 1L, 0);
        assertThat(zeroQty.statusCode()).isEqualTo(400);
        assertThat(parseJson(zeroQty.body()).get("code").asText()).isEqualTo("VALIDATION_ERROR");

        HttpResponse<String> negQty = addCartItem(cartId, 1L, -2);
        assertThat(negQty.statusCode()).isEqualTo(400);

        // Add product 1 (qty 1) then increment (+2 -> 3)
        HttpResponse<String> add1 = addCartItem(cartId, 1L, 1);
        assertThat(add1.statusCode()).isEqualTo(200);
        assertThat(parseJson(add1.body()).get("subtotal").decimalValue()).isEqualByComparingTo("120.00");

        HttpResponse<String> add2 = addCartItem(cartId, 1L, 2);
        assertThat(add2.statusCode()).isEqualTo(200);
        JsonNode cartAfterInc = parseJson(add2.body());
        assertThat(cartAfterInc.get("items").get(0).get("quantity").asInt()).isEqualTo(3);
        assertThat(cartAfterInc.get("subtotal").decimalValue()).isEqualByComparingTo("360.00");

        // PATCH sets exact qty (2)
        HttpResponse<String> patchResp = patch("/api/carts/" + cartId + "/items/1", Map.of("quantity", 2));
        assertThat(patchResp.statusCode()).isEqualTo(200);
        assertThat(parseJson(patchResp.body()).get("items").get(0).get("quantity").asInt()).isEqualTo(2);
        assertThat(parseJson(patchResp.body()).get("subtotal").decimalValue()).isEqualByComparingTo("240.00");

        // PATCH invalid qty -> 400
        HttpResponse<String> patchBad = patch("/api/carts/" + cartId + "/items/1", Map.of("quantity", 0));
        assertThat(patchBad.statusCode()).isEqualTo(400);

        // DELETE removes item -> 204
        HttpResponse<String> delResp = delete("/api/carts/" + cartId + "/items/1");
        assertThat(delResp.statusCode()).isEqualTo(204);

        HttpResponse<String> emptyCart = get("/api/carts/" + cartId);
        assertThat(emptyCart.statusCode()).isEqualTo(200);
        assertThat(parseJson(emptyCart.body()).get("items")).isEmpty();
        assertThat(parseJson(emptyCart.body()).get("subtotal").decimalValue()).isEqualByComparingTo("0.00");
    }

    @Test
    void checkoutSnapshotsPriceAndIsImmutableAfterPriceUpdate() {
        UUID cartId = createCart();
        addCartItem(cartId, 1L, 2); // 120.00 * 2 = 240.00

        // Missing Idempotency-Key -> 400
        HttpResponse<String> missingKey = post("/api/checkout", Map.of("cartId", cartId.toString()));
        assertThat(missingKey.statusCode()).isEqualTo(400);

        // Checkout happy path
        HttpResponse<String> checkoutResp = checkout(cartId, "order-key-1", null);
        assertThat(checkoutResp.statusCode()).isEqualTo(201);
        JsonNode orderJson = parseJson(checkoutResp.body());
        UUID orderId = UUID.fromString(orderJson.get("id").asText());
        assertThat(orderJson.get("status").asText()).isEqualTo("PLACED");
        assertThat(orderJson.get("subtotal").decimalValue()).isEqualByComparingTo("240.00");
        assertThat(orderJson.get("discountAmount").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(orderJson.get("finalTotal").decimalValue()).isEqualByComparingTo("240.00");
        assertThat(orderJson.get("items").get(0).get("unitPriceSnapshot").decimalValue()).isEqualByComparingTo("120.00");
        assertThat(getProductStock(1L)).isEqualTo(8);

        // Update product price in DB
        jdbcTemplate.update("UPDATE products SET unit_price = ? WHERE id = ?", new BigDecimal("199.99"), 1L);

        // Existing order snapshot must remain immutable at 120.00 / 240.00
        HttpResponse<String> getOrderResp = get("/api/orders/" + orderId);
        assertThat(getOrderResp.statusCode()).isEqualTo(200);
        JsonNode fetchedOrder = parseJson(getOrderResp.body());
        assertThat(fetchedOrder.get("subtotal").decimalValue()).isEqualByComparingTo("240.00");
        assertThat(fetchedOrder.get("items").get(0).get("unitPriceSnapshot").decimalValue()).isEqualByComparingTo("120.00");
    }

    @Test
    void idempotencyRetryReturns200SameOrderAndConflictOnDifferentCartOrDoubleCheckout() {
        UUID cart1 = createCart();
        addCartItem(cart1, 2L, 3); // 45.50 * 3 = 136.50

        HttpResponse<String> first = checkout(cart1, "idem-shared-1", null);
        assertThat(first.statusCode()).isEqualTo(201);
        String firstOrderId = parseJson(first.body()).get("id").asText();
        assertThat(getProductStock(2L)).isEqualTo(12);

        // Retry with same idempotency key & same cartId -> 200, same order, stock unchanged
        HttpResponse<String> retry = checkout(cart1, "idem-shared-1", null);
        assertThat(retry.statusCode()).isEqualTo(200);
        assertThat(parseJson(retry.body()).get("id").asText()).isEqualTo(firstOrderId);
        assertThat(getProductStock(2L)).isEqualTo(12);

        // Reuse same idempotency key with DIFFERENT cart -> 409 IDEMPOTENCY_KEY_CONFLICT
        UUID cart2 = createCart();
        addCartItem(cart2, 2L, 1);
        HttpResponse<String> keyConflict = checkout(cart2, "idem-shared-1", null);
        assertThat(keyConflict.statusCode()).isEqualTo(409);
        assertThat(parseJson(keyConflict.body()).get("code").asText()).isEqualTo("IDEMPOTENCY_KEY_CONFLICT");

        // Double checkout of cart1 with a NEW idempotency key -> 409 CART_ALREADY_CHECKED_OUT
        HttpResponse<String> doubleCheckout = checkout(cart1, "idem-brand-new", null);
        assertThat(doubleCheckout.statusCode()).isEqualTo(409);
        assertThat(parseJson(doubleCheckout.body()).get("code").asText()).isEqualTo("CART_ALREADY_CHECKED_OUT");
    }
}
