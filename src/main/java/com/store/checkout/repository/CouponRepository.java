package com.store.checkout.repository;

import com.store.checkout.entity.Coupon;
import com.store.checkout.entity.CouponStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface CouponRepository extends JpaRepository<Coupon, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Coupon c WHERE UPPER(c.code) = UPPER(:code)")
    Optional<Coupon> findByCodeIgnoreCaseForUpdate(@Param("code") String code);

    @Query("SELECT c.milestoneOrderNumber FROM Coupon c ORDER BY c.milestoneOrderNumber ASC")
    List<Integer> findAllMilestoneOrderNumbers();

    long countByStatus(CouponStatus status);
}
