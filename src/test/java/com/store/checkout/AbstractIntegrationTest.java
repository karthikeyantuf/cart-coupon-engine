package com.store.checkout;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class AbstractIntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("checkout_db")
            .withUsername("postgres")
            .withPassword("postgres");

    static {
        POSTGRES.start();
    }

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected ObjectMapper objectMapper;

    protected final HttpClient httpClient = HttpClient.newHttpClient();

    @BeforeEach
    void resetDatabase() {
        jdbcTemplate.execute("""
                TRUNCATE TABLE idempotency_keys, coupons, order_items, orders, cart_items, carts
                RESTART IDENTITY CASCADE
                """);
        jdbcTemplate.execute("""
                UPDATE products SET name = 'Mechanical Keyboard', unit_price = 120.00, available_inventory = 10 WHERE id = 1;
                UPDATE products SET name = 'Wireless Mouse', unit_price = 45.50, available_inventory = 15 WHERE id = 2;
                UPDATE products SET name = 'USB-C Hub', unit_price = 35.00, available_inventory = 8 WHERE id = 3;
                UPDATE products SET name = '4K Monitor', unit_price = 399.99, available_inventory = 2 WHERE id = 4;
                UPDATE products SET name = 'Desk Mat', unit_price = 25.00, available_inventory = 20 WHERE id = 5;
                """);
    }

    protected String baseUrl(String path) {
        return "http://localhost:" + port + path;
    }

    protected HttpResponse<String> sendRequest(String method, String path, Object body, Map<String, String> headers) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl(path)))
                    .header("Accept", "application/json");

            if (headers != null) {
                headers.forEach(builder::header);
            }

            if (body != null) {
                String json = objectMapper.writeValueAsString(body);
                builder.header("Content-Type", "application/json");
                builder.method(method, HttpRequest.BodyPublishers.ofString(json));
            } else {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            }

            return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new RuntimeException("HTTP call failed: " + method + " " + path, e);
        }
    }

    protected HttpResponse<String> get(String path) {
        return sendRequest("GET", path, null, Map.of());
    }

    protected HttpResponse<String> post(String path, Object body) {
        return sendRequest("POST", path, body, Map.of());
    }

    protected HttpResponse<String> post(String path, Object body, Map<String, String> headers) {
        return sendRequest("POST", path, body, headers);
    }

    protected HttpResponse<String> patch(String path, Object body) {
        return sendRequest("PATCH", path, body, Map.of());
    }

    protected HttpResponse<String> delete(String path) {
        return sendRequest("DELETE", path, null, Map.of());
    }

    protected JsonNode parseJson(String body) {
        try {
            return objectMapper.readTree(body);
        } catch (IOException e) {
            throw new RuntimeException("Failed to parse JSON: " + body, e);
        }
    }

    protected UUID createCart() {
        HttpResponse<String> resp = post("/api/carts", null);
        if (resp.statusCode() != 201) {
            throw new IllegalStateException("Expected 201 creating cart, got " + resp.statusCode() + ": " + resp.body());
        }
        return UUID.fromString(parseJson(resp.body()).get("id").asText());
    }

    protected HttpResponse<String> addCartItem(UUID cartId, long productId, int quantity) {
        return post("/api/carts/" + cartId + "/items", Map.of("productId", productId, "quantity", quantity));
    }

    protected HttpResponse<String> checkout(UUID cartId, String idempotencyKey, String couponCode) {
        Map<String, Object> payload = couponCode == null
                ? Map.of("cartId", cartId.toString())
                : Map.of("cartId", cartId.toString(), "couponCode", couponCode);
        return post("/api/checkout", payload, Map.of("Idempotency-Key", idempotencyKey));
    }

    protected UUID placeOrder(long productId, int quantity) {
        UUID cartId = createCart();
        HttpResponse<String> addResp = addCartItem(cartId, productId, quantity);
        if (addResp.statusCode() != 200) {
            throw new IllegalStateException("Failed to add item: " + addResp.body());
        }
        HttpResponse<String> checkoutResp = checkout(cartId, "idem-" + UUID.randomUUID(), null);
        if (checkoutResp.statusCode() != 201) {
            throw new IllegalStateException("Failed to checkout: " + checkoutResp.body());
        }
        return UUID.fromString(parseJson(checkoutResp.body()).get("id").asText());
    }

    protected int getProductStock(long productId) {
        Integer stock = jdbcTemplate.queryForObject(
                "SELECT available_inventory FROM products WHERE id = ?",
                Integer.class,
                productId
        );
        return stock == null ? 0 : stock;
    }
}
