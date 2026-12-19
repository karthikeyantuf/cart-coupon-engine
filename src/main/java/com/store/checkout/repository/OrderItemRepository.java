package com.store.checkout.repository;

import com.store.checkout.entity.OrderItem;
import com.store.checkout.entity.OrderStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {

    List<OrderItem> findByOrderIdOrderByProductIdAsc(UUID orderId);

    @Query("""
            SELECT oi.productId AS productId,
                   MAX(oi.productNameSnapshot) AS productName,
                   SUM(oi.quantity) AS totalQuantityPurchased
            FROM OrderItem oi
            JOIN oi.order o
            WHERE o.status = :status
            GROUP BY oi.productId
            ORDER BY oi.productId ASC
            """)
    List<ProductQuantityProjection> findPurchasedQuantityByProduct(@Param("status") OrderStatus status);

    interface ProductQuantityProjection {
        Long getProductId();

        String getProductName();

        Long getTotalQuantityPurchased();
    }
}
