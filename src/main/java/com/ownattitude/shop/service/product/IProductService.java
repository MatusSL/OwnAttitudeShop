package com.ownattitude.shop.service.product;

import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductSize;
import com.ownattitude.shop.model.Product;
import com.ownattitude.shop.request.AddProductRequest;

import java.util.List;
import java.util.UUID;

public interface IProductService {
    List<Product> getAllActiveProducts();
    List<Product> getActiveProductsByCategory(ProductCategory category);
    List<Product> getActiveProductsBySize(ProductSize size);
    Product getProductById(UUID productId);

    Product saveProduct(AddProductRequest request);

    void deleteProductById(UUID productId);
    void deactivateProductById(UUID productId);
}
