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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RequiredArgsConstructor
@RestController
@RequestMapping("${api.prefix}/products")
public class ProductController {
    private static final String DEFAULT_PAGE = "0";
    private static final String DEFAULT_PAGE_SIZE = "30";

    private final IProductService productService;

    @GetMapping
    public ResponseEntity<ApiResponse> getProducts(
        @RequestParam(defaultValue = DEFAULT_PAGE) int page,
        @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size
    ) {
        ProductResponse response = productService.getAllProducts(page, size);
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
        @RequestParam(defaultValue = DEFAULT_PAGE) int page,
        @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size,
        @PathVariable ProductCategory category
    ) {
        ProductResponse response = productService.getAllProductsByCategory(category, page, size);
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
