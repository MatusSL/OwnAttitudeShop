package com.ownattitude.shop.repository;

import com.ownattitude.shop.entity.Cart;
import com.ownattitude.shop.enums.CartStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CartRepository extends JpaRepository<Cart, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Cart c WHERE c.id = :id")
    Optional<Cart> findByIdForUpdate(@Param("id") UUID id);

    @EntityGraph(attributePaths = {"items", "items.product"})
    Optional<Cart> findByUserIdAndStatus(UUID userId, CartStatus cartStatus);

    @EntityGraph(attributePaths = {"items", "items.product"})
    List<Cart> findAllByUserId(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT c
            FROM Cart c
            WHERE c.user.id = :user_id
                 AND c.status = :status
        """)
    Optional<Cart> findByUserIdForUpdate(
        @Param("user_id") UUID userId,
        @Param("status") CartStatus status
    );

    @Query("""
         SELECT COALESCE(SUM(product.price * item.quantity), 0)
         FROM Cart cart
            JOIN cart.items item
            JOIN item.product product
         WHERE cart.status = com.ownattitude.shop.enums.CartStatus.ACTIVE
            AND cart.user.id = :user_id
        """)
    BigDecimal calculateActiveCartPriceByUserId(@Param("user_id") UUID userId);
}
