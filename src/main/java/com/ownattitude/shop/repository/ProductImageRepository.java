package com.ownattitude.shop.repository;

import com.ownattitude.shop.entity.ProductImage;
import com.ownattitude.shop.enums.ProductImageType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ProductImageRepository extends JpaRepository<ProductImage, UUID> {
    Optional<ProductImage> findByIdAndProductId(UUID id, UUID productId);

    boolean existsByProductIdAndType(UUID productId, ProductImageType type);
}
