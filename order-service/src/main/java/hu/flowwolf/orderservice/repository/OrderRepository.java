package hu.flowwolf.orderservice.repository;

import hu.flowwolf.orderservice.entity.Order;
import hu.flowwolf.orderservice.entity.OrderStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OrderRepository extends JpaRepository<Order, Long> {
    @EntityGraph(attributePaths = "items")
    List<Order> findAllByOrderByIdAsc();

    @EntityGraph(attributePaths = "items")
    List<Order> findByStatusOrderByIdAsc(OrderStatus status);
}
