package com.ownattitude.shop.controller;

import com.ownattitude.shop.dto.OrderDto;
import com.ownattitude.shop.entity.User;
import com.ownattitude.shop.filter.JwtAuthentificationFilter;
import com.ownattitude.shop.response.OrderResponse;
import com.ownattitude.shop.service.order.IOrderService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
    controllers = OrderController.class,
    properties = "api.prefix=/api/v1",
    excludeFilters = @ComponentScan.Filter(
        type = FilterType.ASSIGNABLE_TYPE,
        classes = JwtAuthentificationFilter.class
    )
)
class OrderControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private IOrderService orderService;

    private final UUID userId = UUID.randomUUID();

    @Test
    void defaultsReturnAListWithPaginationMetadata() throws Exception {
        UUID orderId = UUID.randomUUID();
        var pageable = PageRequest.of(0, 20);
        var orders = List.of(OrderDto.builder().id(orderId).build());

        OrderResponse orderResponse = OrderResponse.builder()
            .content(orders)
            .page(0)
            .size(20)
            .totalElements(53)
            .totalPages(3)
            .build();

        when(orderService.getAllOrdersByUserId(userId, pageable))
            .thenReturn(orderResponse);

        mockMvc.perform(get("/api/v1/orders").with(authenticatedUser()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.content").isArray())
            .andExpect(jsonPath("$.data.content[0].id").value(orderId.toString()))
            .andExpect(jsonPath("$.data.page").value(0))
            .andExpect(jsonPath("$.data.size").value(20))
            .andExpect(jsonPath("$.data.totalElements").value(53))
            .andExpect(jsonPath("$.data.totalPages").value(3));

        verify(orderService).getAllOrdersByUserId(userId, pageable);
    }

    @Test
    void pageBeyondTheEndKeepsTotalCount() throws Exception {
        var pageable = PageRequest.of(3, 20);

        OrderResponse orderResponse = OrderResponse.builder()
            .content(null)
            .page(3)
            .size(20)
            .totalElements(53)
            .totalPages(3)
            .build();

        when(orderService.getAllOrdersByUserId(userId, pageable))
            .thenReturn(orderResponse);

        mockMvc.perform(get("/api/v1/orders")
                .param("page", "3").param("size", "20").with(authenticatedUser()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.content").isEmpty())
            .andExpect(jsonPath("$.data.page").value(3))
            .andExpect(jsonPath("$.data.totalElements").value(53))
            .andExpect(jsonPath("$.data.totalPages").value(3));
    }

    @ParameterizedTest
    @CsvSource({"page,-1", "size,0", "size,21", "page,abc", "size,abc", "page,2147483648"})
    void invalidPaginationReturnsBadRequest(String parameter, String value) throws Exception {
        mockMvc.perform(get("/api/v1/orders")
                .param(parameter, value).with(authenticatedUser()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").isString());

        verifyNoInteractions(orderService);
    }

    @Test
    void responseStatusExceptionKeepsItsStatusAndReason() throws Exception {
        when(orderService.getAllOrdersByUserId(userId, PageRequest.of(0, 20)))
            .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Orders unavailable"));

        mockMvc.perform(get("/api/v1/orders").with(authenticatedUser()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.message").value("Orders unavailable"));
    }

    private RequestPostProcessor authenticatedUser() {
        var user = User.builder().id(userId).build();
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
            user, null, List.of(new SimpleGrantedAuthority("USER"))
        ));
    }
}
