package com.store.checkout.service;

import com.store.checkout.dto.response.OrderResponse;
import com.store.checkout.dto.response.OrderResponse.OrderItemResponse;
import com.store.checkout.entity.Order;
import com.store.checkout.entity.OrderItem;
import com.store.checkout.exception.ResourceNotFoundException;
import com.store.checkout.repository.OrderItemRepository;
import com.store.checkout.repository.OrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;

    public OrderService(OrderRepository orderRepository, OrderItemRepository orderItemRepository) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrder(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("ORDER_NOT_FOUND", "Order not found: " + orderId));
        List<OrderItem> items = orderItemRepository.findByOrderIdOrderByProductIdAsc(orderId);
        return toOrderResponse(order, items);
    }

    public OrderResponse toOrderResponse(Order order, List<OrderItem> items) {
        List<OrderItemResponse> itemResponses = items.stream()
                .map(item -> new OrderItemResponse(
                        item.getProductId(),
                        item.getProductNameSnapshot(),
                        item.getUnitPriceSnapshot().setScale(2, RoundingMode.HALF_UP),
                        item.getQuantity(),
                        item.getLineTotal().setScale(2, RoundingMode.HALF_UP)
                ))
                .toList();

        return new OrderResponse(
                order.getId(),
                order.getOrderNumber(),
                order.getCartId(),
                order.getStatus(),
                itemResponses,
                order.getSubtotal().setScale(2, RoundingMode.HALF_UP),
                order.getDiscountAmount().setScale(2, RoundingMode.HALF_UP),
                order.getFinalTotal().setScale(2, RoundingMode.HALF_UP),
                order.getCouponCode(),
                order.getCreatedAt()
        );
    }
}
