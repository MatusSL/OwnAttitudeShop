package com.ownattitude.shop.repository;

import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductImageType;
import com.ownattitude.shop.model.ProductWithCovers;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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
    @Query("SELECT p FROM Product p WHERE p.id IN :product_ids ORDER BY p.id")
    List<Product> findAllByIdInForUpdate(@Param("product_ids") Collection<UUID> productIds);

    @Query(value = """
        SELECT new com.ownattitude.shop.model.ProductWithCovers(
            p, front, back
        )
        FROM Product p
            LEFT JOIN p.images front ON front.type = :frontType
            LEFT JOIN p.images back ON back.type = :backType
        ORDER BY p.createdAt DESC, p.id DESC
        """,
        countQuery = """
            SELECT COUNT(p)
            FROM Product p
                LEFT JOIN p.images front ON front.type = :frontType
                LEFT JOIN p.images back ON back.type = :backType
            """
    )
    Page<ProductWithCovers> findProductWithCoversPage(
        @Param("frontType") ProductImageType frontType,
        @Param("backType") ProductImageType backType,
        Pageable pageable
    );

    @Query(value = """
        SELECT new com.ownattitude.shop.model.ProductWithCovers(
            p, front, back
        )
        FROM Product p
            LEFT JOIN p.images front ON front.type = :frontType
            LEFT JOIN p.images back ON back.type = :backType
        WHERE p.category = :category
        ORDER BY p.createdAt DESC, p.id DESC
        """,
        countQuery = """
            SELECT COUNT(p)
            FROM Product p
                LEFT JOIN p.images front ON front.type = :frontType
                LEFT JOIN p.images back ON back.type = :backType
            WHERE p.category = :category
            """
    )
    Page<ProductWithCovers> findProductWithCoversPageByCategory(
        @Param("frontType") ProductImageType frontType,
        @Param("backType") ProductImageType backType,
        @Param("category") ProductCategory category,
        Pageable pageable
    );

    @EntityGraph(attributePaths = "images")
    @Query("SELECT p FROM Product p WHERE p.id = :product_id")
    Optional<Product> findByIdWithAllImages(@Param("product_id") UUID id);
}
