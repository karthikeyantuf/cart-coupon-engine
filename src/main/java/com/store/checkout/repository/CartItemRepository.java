package com.store.checkout.repository;

import com.store.checkout.entity.CartItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CartItemRepository extends JpaRepository<CartItem, Long> {

    @Query("SELECT ci FROM CartItem ci JOIN FETCH ci.product p WHERE ci.cart.id = :cartId ORDER BY p.id ASC")
    List<CartItem> findByCartIdWithProductOrderByProductIdAsc(@Param("cartId") UUID cartId);

    @Query("""
            SELECT ci.product.id AS productId, ci.quantity AS quantity
            FROM CartItem ci
            WHERE ci.cart.id = :cartId
            ORDER BY ci.product.id ASC
            """)
    List<CartItemLineProjection> findLineItemsForCheckout(@Param("cartId") UUID cartId);

    Optional<CartItem> findByCartIdAndProductId(UUID cartId, Long productId);

    interface CartItemLineProjection {
        Long getProductId();

        Integer getQuantity();
    }
}
