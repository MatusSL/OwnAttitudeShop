package com.ownattitude.shop.service.product;

import com.ownattitude.shop.dto.ProductDto;
import com.ownattitude.shop.dto.ProductWithCoverDto;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.request.AddProductRequest;

import java.util.List;
import java.util.UUID;

public interface IProductService {
    ProductDto getProductById(UUID id);
    List<ProductWithCoverDto> getAllProducts();
    List<ProductWithCoverDto> getAllProductsByCategory(ProductCategory category);

    UUID addProduct(AddProductRequest requestProduct);

    void updateProduct(AddProductRequest product, UUID id);

    void deleteProductById(UUID id);
}
