package com.ownattitude.shop.repository;

import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.enums.OrderStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {
    @Query("""
            SELECT order.id
            FROM Order order
            ORDER BY order.createdAt DESC, order.id DESC
        """)
    Page<UUID> findAllOrderIds(Pageable pageable);

    @Query("""
            SELECT order.id
            FROM Order order
            WHERE order.user.id = :user_id
                    AND order.status = :status
            ORDER BY order.createdAt DESC, order.id DESC
        """)
    Page<UUID> findOrderIdsByUserIdAndStatus(
        @Param("user_id") UUID userId,
        @Param("status") OrderStatus status,
        Pageable pageable
    );

    @EntityGraph(attributePaths = {"user", "items", "items.product"})
    List<Order> findAllByIdIn(Collection<UUID> ids);

    @EntityGraph(attributePaths = "items")
    Optional<Order> findByUser_IdAndIdempotencyKey(UUID userId, UUID idempotencyKey);
}
