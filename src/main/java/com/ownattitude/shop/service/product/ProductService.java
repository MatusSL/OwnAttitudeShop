package com.ownattitude.shop.service.product;

import com.ownattitude.shop.dto.ProductDto;
import com.ownattitude.shop.dto.ProductImageResponse;
import com.ownattitude.shop.dto.ProductWithCoverDto;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.ProductImage;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductImageType;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.model.ProductWithCover;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.request.AddProductRequest;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ProductService implements IProductService {
    private final ProductRepository productRepository;

    @Value("${api.prefix}")
    private String apiPrefix;

    @Override
    public ProductDto getProductById(UUID id) {
        return productRepository
                .findByIdWithAllImages(id)
                .map(product -> toProductDto(product, true))
                .orElseThrow(() -> new ResourceNotFoundException("Product with id " + id + " not found"));
    }

    @Override
    public List<ProductWithCoverDto> getAllProducts() {
        return productRepository
                .findAllWithCover(ProductImageType.COVER)
                .stream()
                .map(this::toProductWithCoverDto)
                .toList();
    }

    @Override
    public List<ProductWithCoverDto> getAllProductsByCategory(ProductCategory category) {
        return productRepository
                .findAllByCategoryWithCover(category,  ProductImageType.COVER)
                .stream()
                .map(this::toProductWithCoverDto)
                .toList();
    }

    @Override
    @Transactional
    public UUID addProduct(AddProductRequest productRequest) {
        Product product = productRequest.toProduct();
        return productRepository.save(product).getId();
    }

    private ProductDto toProductDto(Product product, boolean includeImages) {
        ProductDto productDto = new ProductDto();
        productDto.setId(product.getId());
        if (includeImages) {
            productDto.setImages(product.getImages().stream().map(this::toImageResponse).toList());
        }
        productDto.setName(product.getName());
        productDto.setPrice(product.getPrice());
        productDto.setSize(product.getSize());
        productDto.setWeight(product.getWeight());
        productDto.setStock(product.getStock());
        productDto.setCategory(product.getCategory());
        productDto.setDescription(product.getDescription());
        return productDto;
    }

    private ProductWithCoverDto toProductWithCoverDto(ProductWithCover productWithCover) {
        return new ProductWithCoverDto(
                toProductDto(productWithCover.getProduct(), false),
                productWithCover.getCover() == null ? null : toImageResponse(productWithCover.getCover())
        );
    }

    private ProductImageResponse toImageResponse(ProductImage image) {
        return new ProductImageResponse(
                image.getId(),
                image.getFileName(),
                image.getFileType(),
                image.getType(),
                image.getAltText(),
                image.getSortOrder(),
                "%s/products/%s/images/%s/content".formatted(apiPrefix, image.getProduct().getId(), image.getId())
        );
    }


    @Override
    public void updateProduct(AddProductRequest product, UUID id) {
        Product oldProduct = productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product with id "+ id +" not found"));

        oldProduct.setName(product.getName());
        oldProduct.setPrice(product.getPrice());
        oldProduct.setSize(product.getSize());
        oldProduct.setWeight(product.getWeight());
        oldProduct.setStock(product.getStock());
        oldProduct.setDescription(product.getDescription());
        oldProduct.setCategory(product.getCategory());

        productRepository.save(oldProduct);
    }

    @Override
    public void deleteProductById(UUID id) {
        productRepository.deleteById(id);
    }
}
