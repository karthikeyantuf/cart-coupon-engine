package com.store.checkout.service;

import com.store.checkout.dto.request.CheckoutRequest;
import com.store.checkout.dto.response.OrderResponse;
import com.store.checkout.entity.Cart;
import com.store.checkout.entity.CartStatus;
import com.store.checkout.entity.Coupon;
import com.store.checkout.entity.CouponStatus;
import com.store.checkout.entity.IdempotencyKey;
import com.store.checkout.entity.Order;
import com.store.checkout.entity.OrderItem;
import com.store.checkout.entity.OrderStatus;
import com.store.checkout.entity.Product;
import com.store.checkout.exception.BusinessException;
import com.store.checkout.exception.ConflictException;
import com.store.checkout.exception.ResourceNotFoundException;
import com.store.checkout.repository.CartItemRepository;
import com.store.checkout.repository.CartItemRepository.CartItemLineProjection;
import com.store.checkout.repository.CartRepository;
import com.store.checkout.repository.CouponRepository;
import com.store.checkout.repository.IdempotencyKeyRepository;
import com.store.checkout.repository.OrderItemRepository;
import com.store.checkout.repository.OrderRepository;
import com.store.checkout.repository.ProductRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class CheckoutService {

    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");

    private final CartRepository cartRepository;
    private final CartItemRepository cartItemRepository;
    private final ProductRepository productRepository;
    private final CouponRepository couponRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final OrderService orderService;

    public CheckoutService(CartRepository cartRepository,
                           CartItemRepository cartItemRepository,
                           ProductRepository productRepository,
                           CouponRepository couponRepository,
                           OrderRepository orderRepository,
                           OrderItemRepository orderItemRepository,
                           IdempotencyKeyRepository idempotencyKeyRepository,
                           OrderService orderService) {
        this.cartRepository = cartRepository;
        this.cartItemRepository = cartItemRepository;
        this.productRepository = productRepository;
        this.couponRepository = couponRepository;
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.orderService = orderService;
    }

    @Transactional
    public CheckoutResult checkout(String rawIdempotencyKey, CheckoutRequest request) {
        String idempotencyKey = validateIdempotencyKey(rawIdempotencyKey);

        // a. Check idempotency key first
        Optional<IdempotencyKey> existingKey = idempotencyKeyRepository.findById(idempotencyKey);
        if (existingKey.isPresent()) {
            IdempotencyKey record = existingKey.get();
            if (!record.getCartId().equals(request.cartId())) {
                throw new ConflictException(
                        "IDEMPOTENCY_KEY_CONFLICT",
                        "Idempotency key was already used with a different cart"
                );
            }
            return new CheckoutResult(orderService.getOrder(record.getOrderId()), true);
        }

        // b. Lock Cart (PESSIMISTIC_WRITE)
        Cart cart = cartRepository.findByIdForUpdate(request.cartId())
                .orElseThrow(() -> new ResourceNotFoundException("CART_NOT_FOUND", "Cart not found: " + request.cartId()));

        if (cart.getStatus() != CartStatus.OPEN) {
            Optional<IdempotencyKey> recheckedKey = idempotencyKeyRepository.findById(idempotencyKey);
            if (recheckedKey.isPresent() && recheckedKey.get().getCartId().equals(request.cartId())) {
                return new CheckoutResult(orderService.getOrder(recheckedKey.get().getOrderId()), true);
            }
            throw new ConflictException("CART_ALREADY_CHECKED_OUT", "Cart is already checked out: " + request.cartId());
        }

        List<CartItemLineProjection> cartLines = cartItemRepository.findLineItemsForCheckout(cart.getId());
        if (cartLines.isEmpty()) {
            throw new BusinessException("EMPTY_CART", "Cannot check out an empty cart", HttpStatus.BAD_REQUEST);
        }

        // c. Lines are sorted by productId ASC; lock Product rows before loading into L1 cache to prevent stale reads and deadlocks
        List<LockedLineItem> lockedItems = new ArrayList<>(cartLines.size());
        BigDecimal subtotal = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        for (CartItemLineProjection cartLine : cartLines) {
            Long productId = cartLine.getProductId();
            Product product = productRepository.findByIdForUpdate(productId)
                    .orElseThrow(() -> new ResourceNotFoundException("PRODUCT_NOT_FOUND", "Product not found: " + productId));

            int requestedQty = cartLine.getQuantity();
            if (product.getAvailableInventory() < requestedQty) {
                throw new ConflictException(
                        "INSUFFICIENT_INVENTORY",
                        "Insufficient inventory for product " + product.getId()
                                + " (" + product.getName() + "): requested "
                                + requestedQty + ", available " + product.getAvailableInventory()
                );
            }

            product.setAvailableInventory(product.getAvailableInventory() - requestedQty);

            // d. Compute subtotal from LIVE DB unit_price
            BigDecimal unitPrice = product.getUnitPrice().setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineTotal = unitPrice
                    .multiply(BigDecimal.valueOf(requestedQty))
                    .setScale(2, RoundingMode.HALF_UP);
            subtotal = subtotal.add(lineTotal);

            lockedItems.add(new LockedLineItem(product.getId(), product.getName(), unitPrice, requestedQty, lineTotal));
        }

        subtotal = subtotal.setScale(2, RoundingMode.HALF_UP);

        // e. Validate and lock Coupon if provided
        Coupon coupon = null;
        BigDecimal discountAmount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal finalTotal = subtotal;
        String appliedCouponCode = null;

        if (request.couponCode() != null && !request.couponCode().isBlank()) {
            String normalizedCode = request.couponCode().trim().toUpperCase(Locale.ROOT);
            coupon = couponRepository.findByCodeIgnoreCaseForUpdate(normalizedCode)
                    .orElseThrow(() -> new ResourceNotFoundException("COUPON_NOT_FOUND", "Coupon not found: " + normalizedCode));

            if (coupon.getStatus() != CouponStatus.AVAILABLE) {
                throw new ConflictException("COUPON_NOT_AVAILABLE", "Coupon has already been redeemed: " + coupon.getCode());
            }

            discountAmount = subtotal
                    .multiply(coupon.getDiscountPercent())
                    .divide(ONE_HUNDRED, 2, RoundingMode.HALF_UP);
            finalTotal = subtotal.subtract(discountAmount);
            if (finalTotal.compareTo(BigDecimal.ZERO) < 0) {
                finalTotal = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            } else {
                finalTotal = finalTotal.setScale(2, RoundingMode.HALF_UP);
            }
            appliedCouponCode = coupon.getCode();
        }

        // f. Save Order, OrderItems, mark Coupon REDEEMED, mark Cart CHECKED_OUT, save IdempotencyKey
        Order order = new Order(
                UUID.randomUUID(),
                cart.getId(),
                subtotal,
                discountAmount,
                finalTotal,
                appliedCouponCode,
                OrderStatus.PLACED
        );
        order = orderRepository.saveAndFlush(order);

        if (coupon != null) {
            coupon.setStatus(CouponStatus.REDEEMED);
            coupon.setRedeemedOrderId(order.getId());
            coupon.setRedeemedAt(Instant.now());
            couponRepository.save(coupon);
        }

        List<OrderItem> orderItems = new ArrayList<>(lockedItems.size());
        for (LockedLineItem line : lockedItems) {
            orderItems.add(new OrderItem(
                    order,
                    line.productId(),
                    line.productName(),
                    line.unitPrice(),
                    line.quantity(),
                    line.lineTotal()
            ));
        }
        orderItems = orderItemRepository.saveAll(orderItems);

        cart.setStatus(CartStatus.CHECKED_OUT);
        cartRepository.save(cart);

        idempotencyKeyRepository.saveAndFlush(new IdempotencyKey(idempotencyKey, cart.getId(), order.getId()));

        return new CheckoutResult(orderService.toOrderResponse(order, orderItems), false);
    }

    private String validateIdempotencyKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new BusinessException(
                    "MISSING_IDEMPOTENCY_KEY",
                    "Idempotency-Key header is required and must not be blank",
                    HttpStatus.BAD_REQUEST
            );
        }
        String trimmed = rawKey.trim();
        if (trimmed.length() > 128) {
            throw new BusinessException(
                    "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key header must be at most 128 characters",
                    HttpStatus.BAD_REQUEST
            );
        }
        return trimmed;
    }

    public record CheckoutResult(OrderResponse order, boolean replayed) {
    }

    private record LockedLineItem(
            Long productId,
            String productName,
            BigDecimal unitPrice,
            int quantity,
            BigDecimal lineTotal
    ) {
    }
}
