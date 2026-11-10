package com.ownattitude.shop.service.product;

import com.ownattitude.shop.dto.ProductDto;
import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.request.AddProductRequest;
import com.ownattitude.shop.request.UpdateProductRequest;
import com.ownattitude.shop.response.ProductResponse;
import org.springframework.data.domain.Pageable;

import java.util.UUID;

public interface IProductService {
    ProductDto getProductById(UUID id);

    ProductResponse getAllProducts(Pageable pageable);

    ProductResponse getAllProductsByCategory(ProductCategory category, Pageable pageable);

    UUID addProduct(AddProductRequest requestProduct);

    void replaceProduct(AddProductRequest product, UUID id);

    void patchProduct(UpdateProductRequest product, UUID id);

    void deleteProductById(UUID id);

    void reserveStock(Order order);

    void restoreStock(Order order);
}
