package com.ownattitude.shop.controller;

import com.ownattitude.shop.dto.OrderDto;
import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.response.ApiResponse;
import com.ownattitude.shop.response.OrderResponse;
import com.ownattitude.shop.service.order.IOrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
@RequestMapping("${api.prefix}/orders")
public class OrderController {
    private final IOrderService orderService;

    @GetMapping
    public ResponseEntity<ApiResponse> getOrders(
        @AuthenticationPrincipal User user,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        if (page < 0 || size < 1 || size > 20) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "page must be >= 0 and size must be between 1 and 20"
            );
        }

        Pageable pageable = PageRequest.of(page, size);
        Page<OrderDto> orderDtoPage = orderService.getAllOrdersByUserId(user.getId(), pageable);

        OrderResponse data = getOrderResponse(orderDtoPage);
        return ResponseEntity.ok(new ApiResponse(data, "success"));
    }

    private static OrderResponse getOrderResponse(Page<OrderDto> orderDtoPage) {
        return OrderResponse.builder()
            .content(orderDtoPage.getContent())
            .page(orderDtoPage.getNumber())
            .size(orderDtoPage.getSize())
            .totalElements(orderDtoPage.getTotalElements())
            .totalPages(orderDtoPage.getTotalPages())
            .build();
    }
}
