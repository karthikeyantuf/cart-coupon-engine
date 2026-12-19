package com.store.checkout.service;

import com.store.checkout.dto.request.AddCartItemRequest;
import com.store.checkout.dto.request.UpdateCartItemRequest;
import com.store.checkout.dto.response.CartResponse;
import com.store.checkout.dto.response.CartResponse.CartItemResponse;
import com.store.checkout.entity.Cart;
import com.store.checkout.entity.CartItem;
import com.store.checkout.entity.CartStatus;
import com.store.checkout.entity.Product;
import com.store.checkout.exception.ConflictException;
import com.store.checkout.exception.ResourceNotFoundException;
import com.store.checkout.repository.CartItemRepository;
import com.store.checkout.repository.CartRepository;
import com.store.checkout.repository.ProductRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class CartService {

    private final CartRepository cartRepository;
    private final CartItemRepository cartItemRepository;
    private final ProductRepository productRepository;

    public CartService(CartRepository cartRepository,
                       CartItemRepository cartItemRepository,
                       ProductRepository productRepository) {
        this.cartRepository = cartRepository;
        this.cartItemRepository = cartItemRepository;
        this.productRepository = productRepository;
    }

    @Transactional
    public CartResponse createCart() {
        Cart cart = cartRepository.save(new Cart(UUID.randomUUID(), CartStatus.OPEN));
        return new CartResponse(
                cart.getId(),
                cart.getStatus(),
                List.of(),
                BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                cart.getCreatedAt(),
                cart.getUpdatedAt()
        );
    }

    @Transactional(readOnly = true)
    public CartResponse getCart(UUID cartId) {
        Cart cart = cartRepository.findById(cartId)
                .orElseThrow(() -> new ResourceNotFoundException("CART_NOT_FOUND", "Cart not found: " + cartId));
        return buildCartResponse(cart);
    }

    @Transactional
    public CartResponse addItem(UUID cartId, AddCartItemRequest request) {
        Cart cart = lockOpenCart(cartId);
        Product product = productRepository.findById(request.productId())
                .orElseThrow(() -> new ResourceNotFoundException("PRODUCT_NOT_FOUND", "Product not found: " + request.productId()));

        CartItem item = cartItemRepository.findByCartIdAndProductId(cartId, request.productId())
                .map(existing -> {
                    existing.setQuantity(existing.getQuantity() + request.quantity());
                    return existing;
                })
                .orElseGet(() -> new CartItem(cart, product, request.quantity()));

        cartItemRepository.saveAndFlush(item);
        return buildCartResponse(cart);
    }

    @Transactional
    public CartResponse updateItem(UUID cartId, Long productId, UpdateCartItemRequest request) {
        Cart cart = lockOpenCart(cartId);
        CartItem item = cartItemRepository.findByCartIdAndProductId(cartId, productId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "CART_ITEM_NOT_FOUND",
                        "Product " + productId + " is not in cart " + cartId
                ));

        item.setQuantity(request.quantity());
        cartItemRepository.saveAndFlush(item);
        return buildCartResponse(cart);
    }

    @Transactional
    public void removeItem(UUID cartId, Long productId) {
        lockOpenCart(cartId);
        CartItem item = cartItemRepository.findByCartIdAndProductId(cartId, productId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "CART_ITEM_NOT_FOUND",
                        "Product " + productId + " is not in cart " + cartId
                ));

        cartItemRepository.delete(item);
        cartItemRepository.flush();
    }

    private Cart lockOpenCart(UUID cartId) {
        Cart cart = cartRepository.findByIdForUpdate(cartId)
                .orElseThrow(() -> new ResourceNotFoundException("CART_NOT_FOUND", "Cart not found: " + cartId));
        if (cart.getStatus() != CartStatus.OPEN) {
            throw new ConflictException("CART_NOT_OPEN", "Cart is not open for modifications: " + cartId);
        }
        return cart;
    }

    private CartResponse buildCartResponse(Cart cart) {
        List<CartItem> cartItems = cartItemRepository.findByCartIdWithProductOrderByProductIdAsc(cart.getId());
        List<CartItemResponse> itemResponses = new ArrayList<>(cartItems.size());
        BigDecimal subtotal = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        for (CartItem cartItem : cartItems) {
            Product product = cartItem.getProduct();
            BigDecimal unitPrice = product.getUnitPrice().setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineTotal = unitPrice
                    .multiply(BigDecimal.valueOf(cartItem.getQuantity()))
                    .setScale(2, RoundingMode.HALF_UP);
            subtotal = subtotal.add(lineTotal);
            itemResponses.add(new CartItemResponse(
                    product.getId(),
                    product.getName(),
                    unitPrice,
                    cartItem.getQuantity(),
                    lineTotal
            ));
        }

        return new CartResponse(
                cart.getId(),
                cart.getStatus(),
                itemResponses,
                subtotal.setScale(2, RoundingMode.HALF_UP),
                cart.getCreatedAt(),
                cart.getUpdatedAt()
        );
    }
}
