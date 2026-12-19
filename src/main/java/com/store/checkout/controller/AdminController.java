package com.store.checkout.controller;

import com.store.checkout.dto.response.AdminReportResponse;
import com.store.checkout.dto.response.CouponResponse;
import com.store.checkout.service.AdminService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final AdminService adminService;

    public AdminController(AdminService adminService) {
        this.adminService = adminService;
    }

    @PostMapping("/coupons/generate")
    public ResponseEntity<CouponResponse> generateCoupon() {
        return ResponseEntity.status(HttpStatus.CREATED).body(adminService.generateCoupon());
    }

    @GetMapping("/report")
    public ResponseEntity<AdminReportResponse> getReport() {
        return ResponseEntity.ok(adminService.getReport());
    }
}
