package com.ownattitude.shop.service.product;

import com.ownattitude.shop.dto.ProductDto;
import com.ownattitude.shop.dto.ProductWithCoverDto;
import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.request.AddProductRequest;
import com.ownattitude.shop.request.UpdateProductRequest;

import java.util.List;
import java.util.UUID;

public interface IProductService {
    ProductDto getProductById(UUID id);

    List<ProductWithCoverDto> getAllProducts();

    List<ProductWithCoverDto> getAllProductsByCategory(ProductCategory category);

    UUID addProduct(AddProductRequest requestProduct);

    void replaceProduct(AddProductRequest product, UUID id);

    void patchProduct(UpdateProductRequest product, UUID id);

    void deleteProductById(UUID id);

    void reserveStock(Order order);

    void increaseStock(Order order);
}
