package com.ownattitude.shop.controller;

import com.ownattitude.shop.dto.ProductDto;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.request.AddProductRequest;
import com.ownattitude.shop.request.UpdateProductRequest;
import com.ownattitude.shop.response.ApiResponse;
import com.ownattitude.shop.response.ProductResponse;
import com.ownattitude.shop.service.product.IProductService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.UUID;

@RequiredArgsConstructor
@RestController
@RequestMapping("${api.prefix}/products")
public class ProductController {
    private final IProductService productService;

    @GetMapping
    public ResponseEntity<ApiResponse> getProducts(
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "30") int size
    ) {
        if (page < 0 || size <= 0 || size > 30) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "page must be >= 0 and size must be between 1 and 30"
            );
        }

        Pageable pageable = PageRequest.of(page, size);
        ProductResponse response = productService.getAllProducts(pageable);
        return ResponseEntity.ok(new ApiResponse(response, "success"));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse> getProduct(@PathVariable UUID id) {
        ProductDto productDto = productService.getProductById(id);

        return ResponseEntity.ok(new ApiResponse(
            productDto,
            "success"
        ));
    }

    @GetMapping("/category/{category}")
    public ResponseEntity<ApiResponse> getProductsByCategory(
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "30") int size,
        @PathVariable ProductCategory category
    ) {
        if (page < 0 || size <= 0 || size > 30) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "page must be >= 0 and size must be between 1 and 30"
            );
        }

        Pageable pageable = PageRequest.of(page, size);
        ProductResponse response = productService.getAllProductsByCategory(category, pageable);
        return ResponseEntity.ok(new ApiResponse(response, "success"));
    }

    @PostMapping
    public ResponseEntity<ApiResponse> addProduct(@RequestBody @Valid AddProductRequest requestProduct) {
        UUID productId = productService.addProduct(requestProduct);

        return ResponseEntity.status(HttpStatus.CREATED).body(new ApiResponse(
            Map.of("id", productId),
            "success"
        ));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ApiResponse> replaceProduct(
        @PathVariable UUID id,
        @RequestBody @Valid AddProductRequest requestProduct
    ) {
        productService.replaceProduct(requestProduct, id);
        return ResponseEntity.ok(new ApiResponse(
            requestProduct,
            "success"
        ));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<ApiResponse> patchProduct(
        @PathVariable UUID id,
        @RequestBody @Valid UpdateProductRequest requestProduct
    ) {
        productService.patchProduct(requestProduct, id);
        return ResponseEntity.ok(new ApiResponse(
            requestProduct,
            "success"
        ));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteProduct(@PathVariable UUID id) {
        productService.deleteProductById(id);
        return ResponseEntity.noContent().build();
    }

}
