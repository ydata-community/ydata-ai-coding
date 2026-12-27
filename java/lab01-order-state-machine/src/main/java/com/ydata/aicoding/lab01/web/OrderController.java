package com.ydata.aicoding.lab01.web;

import com.ydata.aicoding.lab01.domain.CreateOrderRequest;
import com.ydata.aicoding.lab01.domain.TransitionRequest;
import com.ydata.aicoding.lab01.domain.WorkOrder;
import com.ydata.aicoding.lab01.exception.OrderAuditException;
import com.ydata.aicoding.lab01.service.OrderService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    public ResponseEntity<WorkOrder> createOrder(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody CreateOrderRequest request) throws OrderAuditException {
        WorkOrder order = orderService.createOrder(idempotencyKey, request.getTitle(), request.getApplicant());
        return ResponseEntity.ok(order);
    }

    @PostMapping("/{id}/transition")
    public ResponseEntity<WorkOrder> transition(
            @PathVariable("id") String orderId,
            @RequestBody TransitionRequest request) {
        WorkOrder updated = orderService.transition(orderId, request.getAction());
        return ResponseEntity.ok(updated);
    }

    @GetMapping("/{id}")
    public ResponseEntity<WorkOrder> getOrder(@PathVariable("id") String orderId) {
        return ResponseEntity.ok(orderService.getOrder(orderId));
    }
}
