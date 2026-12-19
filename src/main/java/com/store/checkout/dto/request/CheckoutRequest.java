package com.store.checkout.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record CheckoutRequest(
        @NotNull(message = "cartId is required")
        UUID cartId,

        @Size(max = 50, message = "couponCode must be at most 50 characters")
        String couponCode
) {
}
