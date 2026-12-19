package com.store.checkout;

import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrencyTest extends AbstractIntegrationTest {

    @Test
    void tenParallelCheckoutsForStockTwoAllowExactlyTwo() throws Exception {
        int threads = 10;
        List<UUID> cartIds = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            UUID cartId = createCart();
            addCartItem(cartId, 4L, 1); // 4K Monitor has stock 2
            cartIds.add(cartId);
        }

        List<Integer> statuses = runConcurrently(threads, i ->
                checkout(cartIds.get(i), "race-stock-" + i, null).statusCode()
        );

        long successCount = statuses.stream().filter(s -> s == 201).count();
        long conflictCount = statuses.stream().filter(s -> s == 409).count();

        assertThat(successCount).isEqualTo(2);
        assertThat(conflictCount).isEqualTo(8);
        assertThat(getProductStock(4L)).isEqualTo(0);
    }

    @Test
    void tenParallelCheckoutsWithSameCouponAllowExactlyOne() throws Exception {
        // Reach milestone 5 and generate a coupon
        for (int i = 0; i < 5; i++) {
            placeOrder(5L, 1);
        }
        HttpResponse<String> couponResp = post("/api/admin/coupons/generate", null);
        assertThat(couponResp.statusCode()).isEqualTo(201);
        String couponCode = parseJson(couponResp.body()).get("code").asText();

        int threads = 10;
        List<UUID> cartIds = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            UUID cartId = createCart();
            addCartItem(cartId, 2L, 1); // Wireless Mouse has stock 15
            cartIds.add(cartId);
        }

        List<Integer> statuses = runConcurrently(threads, i ->
                checkout(cartIds.get(i), "race-coupon-" + i, couponCode).statusCode()
        );

        long successCount = statuses.stream().filter(s -> s == 201).count();
        long conflictCount = statuses.stream().filter(s -> s == 409).count();

        assertThat(successCount).isEqualTo(1);
        assertThat(conflictCount).isEqualTo(9);
        assertThat(getProductStock(2L)).isEqualTo(14);
    }

    @Test
    void fiveParallelCouponGenerationsAtMilestoneAllowExactlyOne() throws Exception {
        for (int i = 0; i < 5; i++) {
            placeOrder(5L, 1);
        }

        List<Integer> statuses = runConcurrently(5, i ->
                post("/api/admin/coupons/generate", null).statusCode()
        );

        long successCount = statuses.stream().filter(s -> s == 201).count();
        long conflictCount = statuses.stream().filter(s -> s == 409).count();

        assertThat(successCount).isEqualTo(1);
        assertThat(conflictCount).isEqualTo(4);

        Integer couponCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM coupons", Integer.class);
        assertThat(couponCount).isEqualTo(1);
    }

    private List<Integer> runConcurrently(int threads, IntTask task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger completed = new AtomicInteger();

        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int index = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        return task.run(index);
                    } finally {
                        completed.incrementAndGet();
                    }
                }));
            }

            ready.await();
            start.countDown();

            List<Integer> results = new ArrayList<>(threads);
            for (Future<Integer> future : futures) {
                results.add(future.get());
            }
            assertThat(completed.get()).isEqualTo(threads);
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface IntTask {
        int run(int index);
    }
}
