package com.ownattitude.shop.controller;

import com.ownattitude.shop.model.Product;
import com.ownattitude.shop.response.ApiResponse;
import com.ownattitude.shop.service.image.IImageStorageService;
import com.ownattitude.shop.service.product.IProductService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RequiredArgsConstructor
@RestController
@RequestMapping("${api.prefix}/products")
public class ProductController {
    private final IProductService productService;
    private final IImageStorageService productImageService;

    public ResponseEntity<ApiResponse> getAllProducts() {
        List<Product> products = productService.getAllActiveProducts();
        return ResponseEntity.ok(new ApiResponse(HttpStatus.OK, products));
    }
}
