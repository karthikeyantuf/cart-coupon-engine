package com.store.checkout.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;

@Validated
@ConfigurationProperties(prefix = "app.rewards")
public class RewardsProperties {

    @Min(1)
    private int nthOrder = 5;

    @DecimalMin(value = "0.01")
    @DecimalMax(value = "100.00")
    private BigDecimal discountPercent = new BigDecimal("10");

    public int getNthOrder() {
        return nthOrder;
    }

    public void setNthOrder(int nthOrder) {
        this.nthOrder = nthOrder;
    }

    public BigDecimal getDiscountPercent() {
        return discountPercent;
    }

    public void setDiscountPercent(BigDecimal discountPercent) {
        this.discountPercent = discountPercent;
    }
}
