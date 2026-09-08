package com.ownattitude.shop.controller;

import com.ownattitude.shop.dto.ProductDto;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.request.AddProductRequest;
import com.ownattitude.shop.request.UpdateProductRequest;
import com.ownattitude.shop.response.ApiResponse;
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
    private final IProductService productService;

    @GetMapping("/")
    public ResponseEntity<ApiResponse> getProducts() {
        var productWithCoverDtos = productService.getAllProducts();

        return ResponseEntity.ok(new ApiResponse(
                HttpStatus.OK,
                productWithCoverDtos,
                "success"
        ));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse> getProduct(@PathVariable UUID id) {
        ProductDto productDto = productService.getProductById(id);
        return ResponseEntity.ok(new ApiResponse(
                HttpStatus.OK,
                productDto,
                "success"
        ));
    }

    @GetMapping("/category/{category}")
    public ResponseEntity<ApiResponse> getProductsByCategory(@PathVariable ProductCategory category) {
        var categoryProductsDto = productService.getAllProductsByCategory(category);

        return ResponseEntity.ok(new ApiResponse(
                HttpStatus.OK,
                categoryProductsDto,
                "success"
        ));
    }

    @PostMapping("/")
    public ResponseEntity<ApiResponse> addProduct(@RequestBody @Valid AddProductRequest requestProduct) {
        UUID productId = productService.addProduct(requestProduct);
        return ResponseEntity.status(HttpStatus.CREATED).body(new ApiResponse(
                HttpStatus.CREATED,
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
                HttpStatus.OK,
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
                HttpStatus.OK,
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
