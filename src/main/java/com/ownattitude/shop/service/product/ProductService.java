package com.ownattitude.shop.service.product;

import com.ownattitude.shop.dto.ProductDto;
import com.ownattitude.shop.dto.ProductImageResponse;
import com.ownattitude.shop.dto.ProductWithCoverDto;
import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.entity.OrderItem;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.ProductImage;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductImageType;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.model.ProductWithCover;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.request.AddProductRequest;
import com.ownattitude.shop.request.UpdateProductRequest;
import com.ownattitude.shop.response.ProductResponse;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ProductService implements IProductService {
    private final ProductRepository productRepository;
    private final EntityManager entityManager;

    @Value("${api.prefix}")
    private String apiPrefix;

    @Override
    public ProductDto getProductById(UUID id) {
        return productRepository
            .findByIdWithAllImages(id)
            .map(product -> toProductDto(product, true))
            .orElseThrow(() -> new ResourceNotFoundException(
                "Product not found",
                "product",
                id.toString()
            ));
    }

    @Override
    public ProductResponse getAllProducts(Pageable pageable) {
        Page<UUID> uuidPage = productRepository.findAllIdsInOrder(pageable);
        Page<ProductWithCoverDto> sortedPage = getSortedProductDtoPage(pageable, uuidPage);
        return getProductResponse(sortedPage);
    }

    @Override
    public ProductResponse getAllProductsByCategory(ProductCategory category, Pageable pageable) {
        Page<UUID> uuidPage = productRepository.findAllIdsInOrderByCategory(category, pageable);
        Page<ProductWithCoverDto> sortedPage = getSortedProductDtoPage(pageable, uuidPage);
        return getProductResponse(sortedPage);
    }

    @Override
    public UUID addProduct(AddProductRequest productRequest) {
        log.info("Attempting to add product: {}", productRequest.toString());

        Product product = productRequest.toProduct();
        UUID productId = productRepository.save(product).getId();

        log.info("Product with id {} successfully added", productId);
        return productId;
    }

    @Override
    public void replaceProduct(AddProductRequest product, UUID id) {
        log.info("Attempting to replace product with id: {} with {}", id, product);

        Product oldProduct = findProduct(id);

        oldProduct.setName(product.getName());
        oldProduct.setPrice(product.getPrice());
        oldProduct.setSize(product.getSize());
        oldProduct.setWeight(product.getWeight());
        oldProduct.setStock(product.getStock());
        oldProduct.setDescription(product.getDescription());
        oldProduct.setCategory(product.getCategory());

        productRepository.save(oldProduct);
        log.info("Product with id {} successfully replaced", id);
    }

    @Override
    public void patchProduct(UpdateProductRequest product, UUID id) {
        log.info("Attempting to patch product with id: {} with {}", id, product);

        Product oldProduct = findProduct(id);

        if (product.getName() != null) {
            oldProduct.setName(product.getName());
        }
        if (product.getPrice() != null) {
            oldProduct.setPrice(product.getPrice());
        }
        if (product.getSize() != null) {
            oldProduct.setSize(product.getSize());
        }
        if (product.getWeight() != null) {
            oldProduct.setWeight(product.getWeight());
        }
        if (product.getStock() != null) {
            oldProduct.setStock(product.getStock());
        }
        if (product.getDescription() != null) {
            oldProduct.setDescription(product.getDescription());
        }
        if (product.getCategory() != null) {
            oldProduct.setCategory(product.getCategory());
        }

        productRepository.save(oldProduct);
        log.info("Product with id {} successfully patched", id);
    }

    @Override
    public void deleteProductById(UUID id) {
        productRepository.deleteById(id);
        log.info("Product with id {} successfully deleted", id);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveStock(Order order) {
        Map<UUID, Integer> quantities = new HashMap<>();

        for (OrderItem item : order.getItems()) {
            if (item.getQuantity() <= 0) {
                throw new IllegalStateException("Purchased quantity must be positive");
            }

            quantities.merge(item.getProduct().getId(), item.getQuantity(), Math::addExact);
        }

        List<Product> products = productRepository.findAllByIdInForUpdate(quantities.keySet());
        if (products.size() != quantities.size()) {
            throw new IllegalStateException("An ordered product no longer exists");
        }

        products.forEach(entityManager::refresh);

        for (Product product : products) {
            int remainingStock = product.getStock() - quantities.get(product.getId());
            if (remainingStock < 0) {
                throw new IllegalStateException("Cannot buy more than stock");
            }

            product.setStock(remainingStock);
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreStock(Order order) throws IllegalStateException {
        Map<UUID, Integer> quantities = new HashMap<>();

        for (OrderItem item : order.getItems()) {
            UUID productId = item.getProduct().getId();
            quantities.merge(productId, item.getQuantity(), Math::addExact);
        }

        Set<UUID> productIds = quantities.keySet();
        List<Product> products = productRepository.findAllByIdInForUpdate(productIds);

        if (products.size() != quantities.size()) {
            throw new IllegalStateException("An ordered product no longer exists");
        }

        products.forEach(entityManager::refresh);

        for (Product product : products) {
            int newStock = product.getStock() + quantities.get(product.getId());
            product.setStock(newStock);
        }
    }

    private static ProductResponse getProductResponse(Page<ProductWithCoverDto> productPage) {
        return ProductResponse.builder()
            .content(productPage.getContent())
            .page(productPage.getNumber())
            .size(productPage.getSize())
            .totalElements(productPage.getTotalElements())
            .totalPages(productPage.getTotalPages())
            .build();
    }


    private Page<ProductWithCoverDto> getSortedProductDtoPage(Pageable pageable, Page<UUID> uuidPage) {
        if (uuidPage.isEmpty()) {
            return new PageImpl<>(List.of(), pageable, uuidPage.getTotalElements());
        }

        List<ProductWithCover> products = productRepository
            .findAllByIdInAndCoverType(uuidPage.getContent(), ProductImageType.COVER);

        Map<UUID, ProductWithCover> uuidToProduct = products.stream()
            .collect(Collectors.toMap(pwc -> pwc.getProduct().getId(), Function.identity()));

        return uuidPage.map(id -> toProductWithCoverDto(uuidToProduct.get(id)));
    }

    private ProductDto toProductDto(Product product, boolean includeImages) {
        ProductDto.ProductDtoBuilder productDto = ProductDto.builder()
            .id(product.getId())
            .images(
                product.getImages()
                    .stream()
                    .map(this::toImageResponse)
                    .toList()
            ).name(product.getName())
            .price(product.getPrice())
            .size(product.getSize())
            .weight(product.getWeight())
            .stock(product.getStock())
            .description(product.getDescription())
            .category(product.getCategory());

        if (includeImages) {
            productDto.images(
                product.getImages()
                    .stream()
                    .map(this::toImageResponse)
                    .toList()
            );
        }

        return productDto.build();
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


    private Product findProduct(UUID id) {
        return productRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException(
                "Product not found",
                "product",
                id.toString()
            ));
    }

}
