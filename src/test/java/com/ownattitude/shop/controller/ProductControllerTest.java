package com.ownattitude.shop.controller;

import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.service.product.IProductService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProductControllerTest {
    private final IProductService products = mock(IProductService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ProductController(products))
        .addPlaceholderValue("api.prefix", "/api/v1")
        .build();

    @Test
    void bothCatalogEndpointsDefaultToFirstPageAndThirtyProducts() throws Exception {
        mvc.perform(get("/api/v1/products"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/products/category/TSHIRT"))
            .andExpect(status().isOk());

        verify(products).getAllProducts(0, 30);
        verify(products).getAllProductsByCategory(ProductCategory.TSHIRT, 0, 30);
    }
}
