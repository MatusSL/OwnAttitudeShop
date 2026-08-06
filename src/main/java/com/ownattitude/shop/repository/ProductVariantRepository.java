package com.ownattitude.shop.repository;

import com.ownattitude.shop.entity.ProductVariant;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductVariantRepository
        extends JpaRepository<ProductVariant, UUID> {
    Optional<ProductVariant> findBySku(String sku);

    List<ProductVariant> findAllByProduct_IdAndActiveTrue(UUID productId);

    boolean existsBySku(String sku);
}
