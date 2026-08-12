package com.ownattitude.shop.repository;

import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductSize;
import com.ownattitude.shop.model.Product;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductRepository extends JpaRepository<Product, UUID> {
    @EntityGraph(attributePaths = "images")
    List<Product> findAllByActiveTrue();

    @EntityGraph(attributePaths = "images")
    List<Product> findAllByActiveTrueAndSize(ProductSize size);

    @EntityGraph(attributePaths = "images")
    List<Product> findAllByActiveTrueAndCategory(ProductCategory category);}
