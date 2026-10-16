package com.ownattitude.shop.repository;

import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductImageType;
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
                ON image.type = :coverType
        """)
    List<ProductWithCover> findAllWithCover(@Param("coverType") ProductImageType coverType);

    @EntityGraph(attributePaths = "images")
    @Query("""
            SELECT product
            FROM Product product
            WHERE product.id = :id
        """)
    Optional<Product> findByIdWithAllImages(@Param("id") UUID id);

    @Query("""
            SELECT new com.ownattitude.shop.model.ProductWithCover(
                product, image
            )
            FROM Product product
            LEFT JOIN product.images image
                ON image.type = :coverType
            WHERE product.category = :category
        """)
    List<ProductWithCover> findAllByCategoryWithCover(
        @Param("category") ProductCategory category,
        @Param("coverType") ProductImageType coverType
    );
}
