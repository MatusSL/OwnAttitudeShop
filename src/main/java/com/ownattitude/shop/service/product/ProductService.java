package com.ownattitude.shop.service.product;

import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductSize;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.model.Product;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.request.AddProductRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ProductService implements IProductService {
    private final ProductRepository productRepository;

    @Override
    public List<Product> getAllActiveProducts() {
        return productRepository.findAllByActiveTrue();
    }

    @Override
    public List<Product> getActiveProductsByCategory(ProductCategory category) {
        return productRepository.findAllByActiveTrueAndCategory(category);
    }

    @Override
    public List<Product> getActiveProductsBySize(ProductSize size) {
        return productRepository.findAllByActiveTrueAndSize(size);
    }

    @Override
    public Product getProductById(UUID productId) {
        return productRepository
                .findById(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product wth id "+ productId +" not found"));
    }

    private Product createProduct(AddProductRequest request) {
        return new Product(
                request.getName(),
                request.getCategory(),
                request.getSize(),
                request.getPrice(),
                request.getDescription()
        );
    }

    @Override
    public Product saveProduct(AddProductRequest request) {
        Product product = createProduct(request);
        return productRepository.save(product);
    }

    @Override
    public void deleteProductById(UUID productId) {
        productRepository.deleteById(productId);
    }

    @Override
    public void deactivateProductById(UUID productId) {
        Product product = getProductById(productId);
        product.setActive(false);
        productRepository.save(product);
    }
}