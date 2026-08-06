package com.ownattitude.shop.product;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ProductRepository extends JpaRepository<Product, UUID> {
    Optional<Product> findBySlugAndActiveTrue(String slug);

    boolean existsBySlug(String slug);
}
