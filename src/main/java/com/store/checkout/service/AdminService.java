package com.store.checkout.service;

import com.store.checkout.config.RewardsProperties;
import com.store.checkout.dto.response.AdminReportResponse;
import com.store.checkout.dto.response.AdminReportResponse.CouponSummary;
import com.store.checkout.dto.response.AdminReportResponse.ProductQuantityReport;
import com.store.checkout.dto.response.CouponResponse;
import com.store.checkout.entity.Coupon;
import com.store.checkout.entity.CouponStatus;
import com.store.checkout.entity.OrderStatus;
import com.store.checkout.exception.ConflictException;
import com.store.checkout.repository.CouponRepository;
import com.store.checkout.repository.OrderItemRepository;
import com.store.checkout.repository.OrderRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class AdminService {

    private static final String CODE_PREFIX = "REWARD-";
    private static final String CODE_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final int CODE_RANDOM_LENGTH = 8;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final CouponRepository couponRepository;
    private final RewardsProperties rewardsProperties;

    public AdminService(OrderRepository orderRepository,
                        OrderItemRepository orderItemRepository,
                        CouponRepository couponRepository,
                        RewardsProperties rewardsProperties) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.couponRepository = couponRepository;
        this.rewardsProperties = rewardsProperties;
    }

    @Transactional
    public CouponResponse generateCoupon() {
        long totalOrders = orderRepository.countByStatus(OrderStatus.PLACED);
        int nthOrder = rewardsProperties.getNthOrder();

        Set<Integer> rewardedMilestones = new HashSet<>(couponRepository.findAllMilestoneOrderNumbers());
        Integer eligibleMilestone = findLowestUnrewardedMilestone(totalOrders, nthOrder, rewardedMilestones);

        if (eligibleMilestone == null) {
            throw new ConflictException(
                    "NO_ELIGIBLE_MILESTONE",
                    "No unrewarded order milestone available (totalOrders=" + totalOrders + ", nthOrder=" + nthOrder + ")"
            );
        }

        BigDecimal discountPercent = rewardsProperties.getDiscountPercent().setScale(2, RoundingMode.HALF_UP);
        Coupon coupon = new Coupon(generateCouponCode(), discountPercent, eligibleMilestone, CouponStatus.AVAILABLE);

        try {
            Coupon saved = couponRepository.saveAndFlush(coupon);
            return toCouponResponse(saved);
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException(
                    "NO_ELIGIBLE_MILESTONE",
                    "Milestone " + eligibleMilestone + " has already been rewarded"
            );
        }
    }

    @Transactional(readOnly = true)
    public AdminReportResponse getReport() {
        long totalOrders = orderRepository.countByStatus(OrderStatus.PLACED);
        BigDecimal grossRevenue = scaleMoney(orderRepository.sumSubtotalByStatus(OrderStatus.PLACED));
        BigDecimal totalDiscountsGranted = scaleMoney(orderRepository.sumDiscountAmountByStatus(OrderStatus.PLACED));
        BigDecimal netRevenue = scaleMoney(orderRepository.sumFinalTotalByStatus(OrderStatus.PLACED));

        List<ProductQuantityReport> purchasedByProduct = orderItemRepository
                .findPurchasedQuantityByProduct(OrderStatus.PLACED)
                .stream()
                .map(row -> new ProductQuantityReport(
                        row.getProductId(),
                        row.getProductName(),
                        row.getTotalQuantityPurchased() == null ? 0L : row.getTotalQuantityPurchased()
                ))
                .toList();

        long availableCoupons = couponRepository.countByStatus(CouponStatus.AVAILABLE);
        long redeemedCoupons = couponRepository.countByStatus(CouponStatus.REDEEMED);
        long generatedCoupons = availableCoupons + redeemedCoupons;

        return new AdminReportResponse(
                totalOrders,
                grossRevenue,
                totalDiscountsGranted,
                netRevenue,
                purchasedByProduct,
                new CouponSummary(generatedCoupons, availableCoupons, redeemedCoupons)
        );
    }

    private Integer findLowestUnrewardedMilestone(long totalOrders, int nthOrder, Set<Integer> rewardedMilestones) {
        for (int milestone = nthOrder; milestone <= totalOrders; milestone += nthOrder) {
            if (!rewardedMilestones.contains(milestone)) {
                return milestone;
            }
        }
        return null;
    }

    private String generateCouponCode() {
        StringBuilder sb = new StringBuilder(CODE_PREFIX.length() + CODE_RANDOM_LENGTH);
        sb.append(CODE_PREFIX);
        for (int i = 0; i < CODE_RANDOM_LENGTH; i++) {
            sb.append(CODE_CHARS.charAt(SECURE_RANDOM.nextInt(CODE_CHARS.length())));
        }
        return sb.toString();
    }

    private BigDecimal scaleMoney(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    private CouponResponse toCouponResponse(Coupon coupon) {
        return new CouponResponse(
                coupon.getId(),
                coupon.getCode(),
                coupon.getDiscountPercent().setScale(2, RoundingMode.HALF_UP),
                coupon.getMilestoneOrderNumber(),
                coupon.getStatus(),
                coupon.getRedeemedOrderId(),
                coupon.getCreatedAt(),
                coupon.getRedeemedAt()
        );
    }
}
