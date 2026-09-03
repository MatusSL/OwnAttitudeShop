package com.ownattitude.shop.repository;

import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.model.ProductWithCover;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductRepository extends JpaRepository<Product, UUID> {
    @Query("""
        SELECT new com.ownattitude.shop.model.ProductWithCover (
            product, image
        )
        FROM Product product
        LEFT JOIN product.images image
            ON image.type = com.ownattitude.shop.enums.ProductImageType.COVER
    """)
    List<ProductWithCover> findAllWithCover();

    @EntityGraph(attributePaths = "images")
    @Query("""
        SELECT product
        FROM Product product
        WHERE product.id = :id
    """)
    Optional<Product> findByIdWithAllImages(@Param("id") UUID id);

    List<Product> findAllByCategory(ProductCategory category);
}
