package com.store.checkout.repository;

import com.store.checkout.entity.Order;
import com.store.checkout.entity.OrderStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    long countByStatus(OrderStatus status);

    Optional<Order> findByCartId(UUID cartId);

    @Query("SELECT COALESCE(SUM(o.subtotal), 0) FROM Order o WHERE o.status = :status")
    BigDecimal sumSubtotalByStatus(@Param("status") OrderStatus status);

    @Query("SELECT COALESCE(SUM(o.discountAmount), 0) FROM Order o WHERE o.status = :status")
    BigDecimal sumDiscountAmountByStatus(@Param("status") OrderStatus status);

    @Query("SELECT COALESCE(SUM(o.finalTotal), 0) FROM Order o WHERE o.status = :status")
    BigDecimal sumFinalTotalByStatus(@Param("status") OrderStatus status);
}
