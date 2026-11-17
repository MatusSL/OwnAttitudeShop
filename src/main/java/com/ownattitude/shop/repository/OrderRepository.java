package com.ownattitude.shop.repository;

import com.ownattitude.shop.entity.Order;
import com.ownattitude.shop.enums.OrderStatus;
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

public interface OrderRepository extends JpaRepository<Order, UUID> {
    @EntityGraph(attributePaths = {"items", "items.product"})
    Optional<Order> findByUserIsNullAndIdempotencyKey(UUID idempotencyKey);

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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT order
            FROM Order order
            WHERE order.id = :order_id
        """)
    @EntityGraph(attributePaths = {"user", "items", "items.product"})
    Optional<Order> findByIdForUpdate(@Param("order_id") UUID orderId);

    @EntityGraph(attributePaths = {"user", "items", "items.product"})
    List<Order> findAllByIdIn(Collection<UUID> ids);

    @EntityGraph(attributePaths = "items")
    Optional<Order> findByUser_IdAndIdempotencyKey(UUID userId, UUID idempotencyKey);
}
