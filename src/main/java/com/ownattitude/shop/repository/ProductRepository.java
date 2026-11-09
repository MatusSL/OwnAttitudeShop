package com.ownattitude.shop.repository;

import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductImageType;
import com.ownattitude.shop.model.ProductWithCover;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductRepository extends JpaRepository<Product, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Product p WHERE p.id IN :product_id ORDER BY p.id")
    List<Product> findAllByIdInForUpdate(@Param("product_id") Collection<UUID> productIds);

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
    @Query("SELECT p FROM Product p WHERE p.id = :product_id")
    Optional<Product> findByIdWithAllImages(@Param("product_id") UUID id);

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
