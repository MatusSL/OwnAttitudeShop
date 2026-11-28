package com.ownattitude.shop.service.product;

import com.ownattitude.shop.dto.ProductDto;
import com.ownattitude.shop.dto.ProductImageDto;
import com.ownattitude.shop.dto.ProductWithCoversDto;
import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.entity.OrderItem;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.ProductImage;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductImageType;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.exceptions.StockUnavailableException;
import com.ownattitude.shop.model.ProductWithCovers;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.request.AddProductRequest;
import com.ownattitude.shop.request.UpdateProductRequest;
import com.ownattitude.shop.response.ProductResponse;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class ProductService implements IProductService {
    private static final int FIRST_PAGE = 0;
    private static final int MIN_PAGE_SIZE = 1;
    private static final int MAX_PAGE_SIZE = 30;

    private final ProductRepository productRepository;
    private final EntityManager entityManager;

    @Value("${api.prefix}")
    private String apiPrefix;

    @Override
    @Cacheable(cacheNames = "product-detail-v1", key = "#p0", cacheResolver = "productCacheResolver",
        condition = "!T(org.springframework.transaction.support.TransactionSynchronizationManager).isActualTransactionActive()")
    public ProductDto getProductById(UUID id) {
        return productRepository
            .findByIdWithAllImages(id)
            .map(product -> toProductDto(product, true))
            .orElseThrow(() -> productNotFound(id));
    }

    @Override
    @Cacheable(cacheNames = "product-list-v1", key = "#p0 + ':' + #p1", cacheResolver = "productCacheResolver",
        condition = "#p0 == 0 && #p1 == 30 && "
            + "!T(org.springframework.transaction.support.TransactionSynchronizationManager).isActualTransactionActive()")
    public ProductResponse getAllProducts(int page, int size) {
        Pageable pageable = productPageRequest(page, size);

        Page<ProductWithCovers> productsPage = productRepository.findProductWithCoversPage(
            ProductImageType.FRONT_COVER,
            ProductImageType.BACK_COVER,
            pageable
        );

        return getProductResponse(productsPage);
    }

    @Override
    @Cacheable(cacheNames = "product-category-v1", key = "#p0.name() + ':' + #p1 + ':' + #p2",
        cacheResolver = "productCacheResolver",
        condition = "#p0 != null && #p1 == 0 && #p2 == 30 && "
            + "!T(org.springframework.transaction.support.TransactionSynchronizationManager).isActualTransactionActive()")
    public ProductResponse getAllProductsByCategory(ProductCategory category, int page, int size) {
        Pageable pageable = productPageRequest(page, size);

        Page<ProductWithCovers> productsPage = productRepository.findProductWithCoversPageByCategory(
            ProductImageType.FRONT_COVER,
            ProductImageType.BACK_COVER,
            category,
            pageable
        );

        return getProductResponse(productsPage);
    }

    private static Pageable productPageRequest(int page, int size) {
        if (page < FIRST_PAGE || size < MIN_PAGE_SIZE || size > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "page must be >= " + FIRST_PAGE + " and size must be between "
                    + MIN_PAGE_SIZE + " and " + MAX_PAGE_SIZE
            );
        }

        return PageRequest.of(page, size);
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
    @CacheEvict(cacheNames = "product-detail-v1", key = "#p1", cacheResolver = "productCacheResolver")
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
    @CacheEvict(cacheNames = "product-detail-v1", key = "#p1", cacheResolver = "productCacheResolver")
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
    @CacheEvict(cacheNames = "product-detail-v1", key = "#p0", cacheResolver = "productCacheResolver")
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

        for (Product product : lockOrderedProducts(quantities.keySet())) {
            int remainingStock = product.getStock() - quantities.get(product.getId());
            if (remainingStock < 0) {
                throw new StockUnavailableException("Cannot buy more than stock");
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

        for (Product product : lockOrderedProducts(quantities.keySet())) {
            int newStock = product.getStock() + quantities.get(product.getId());
            product.setStock(newStock);
        }
    }

    private List<Product> lockOrderedProducts(Set<UUID> productIds) {
        List<Product> products = productRepository.findAllByIdInForUpdate(productIds);

        if (products.size() != productIds.size()) {
            throw new IllegalStateException("An ordered product no longer exists");
        }

        products.forEach(entityManager::refresh);
        return products;
    }

    private ProductResponse getProductResponse(Page<ProductWithCovers> productPage) {
        return ProductResponse.builder()
            .content(
                productPage.getContent()
                    .stream()
                    .map(this::toProductWithCoversDto)
                    .toList()
            )
            .page(productPage.getNumber())
            .size(productPage.getSize())
            .totalElements(productPage.getTotalElements())
            .totalPages(productPage.getTotalPages())
            .build();
    }

    private ProductWithCoversDto toProductWithCoversDto(ProductWithCovers product) {
        return ProductWithCoversDto.builder()
            .product(toProductDto(product.getProduct(), false))
            .frontImageDto(toProductImageDto(product.getFrontCover()))
            .backImageDto(toProductImageDto(product.getBackCover()))
            .build();
    }


    private ProductDto toProductDto(Product product, boolean includeImages) {
        ProductDto.ProductDtoBuilder productDtoBuilder = ProductDto.builder()
            .id(product.getId())
            .name(product.getName())
            .price(product.getPrice())
            .size(product.getSize())
            .weight(product.getWeight())
            .stock(product.getStock())
            .description(product.getDescription())
            .category(product.getCategory());

        if (includeImages) {
            productDtoBuilder.images(
                product.getImages()
                    .stream()
                    .map(this::toProductImageDto)
                    .toList()
            );
        }

        return productDtoBuilder.build();
    }

    private ProductImageDto toProductImageDto(ProductImage image) {
        if (image == null) {
            return null;
        }
        return new ProductImageDto(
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
            .orElseThrow(() -> productNotFound(id));
    }

    private static ResourceNotFoundException productNotFound(UUID id) {
        return new ResourceNotFoundException("Product not found", "product", id.toString());
    }

}
