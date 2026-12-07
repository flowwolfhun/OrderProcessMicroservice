package hu.flowwolf.orderservice.service;

import hu.flowwolf.orderservice.client.ProductClient;
import hu.flowwolf.orderservice.dto.CreateOrderRequest;
import hu.flowwolf.orderservice.dto.OrderResponse;
import hu.flowwolf.orderservice.entity.Order;
import hu.flowwolf.orderservice.entity.OrderStatus;
import hu.flowwolf.orderservice.exception.InvalidOrderException;
import hu.flowwolf.orderservice.exception.InvalidOrderTransitionException;
import hu.flowwolf.orderservice.exception.OrderNotFoundException;
import hu.flowwolf.orderservice.repository.OrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class OrderService {
    private final OrderRepository orderRepository;
    private final ProductClient productClient;

    public OrderService(OrderRepository orderRepository, ProductClient productClient) {
        this.orderRepository = orderRepository;
        this.productClient = productClient;
    }

    public OrderResponse create(CreateOrderRequest request) {
        Set<Long> productIds = new HashSet<>();
        for (CreateOrderRequest.Item item : request.items()) {
            if (!productIds.add(item.productId())) {
                throw new InvalidOrderException("Duplicate product ID " + item.productId() + ".");
            }
        }

        var order = new Order(request.customerEmail(),
                LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS));
        for (CreateOrderRequest.Item item : request.items()) {
            ProductClient.Product product = productClient.getProduct(item.productId());
            order.addItem(product.id(), product.title(), item.quantity(), product.price());
        }
        return toResponse(orderRepository.save(order));
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> list(OrderStatus status) {
        List<Order> orders = status == null
                ? orderRepository.findAllByOrderByIdAsc()
                : orderRepository.findByStatusOrderByIdAsc(status);
        return orders.stream().map(OrderService::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public OrderResponse get(Long id) {
        return toResponse(findOrder(id));
    }

    @Transactional
    public OrderResponse confirm(Long id) {
        return transition(id, OrderStatus.CONFIRMED);
    }

    @Transactional
    public OrderResponse cancel(Long id) {
        return transition(id, OrderStatus.CANCELLED);
    }

    private OrderResponse transition(Long id, OrderStatus target) {
        Order order = findOrder(id);
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new InvalidOrderTransitionException(id, order.getStatus(), target);
        }
        order.setStatus(target);
        return toResponse(order);
    }

    private Order findOrder(Long id) {
        return orderRepository.findById(id).orElseThrow(() -> new OrderNotFoundException(id));
    }

    private static OrderResponse toResponse(Order order) {
        List<OrderResponse.Item> items = order.getItems().stream()
                .map(item -> new OrderResponse.Item(
                        item.getProductId(), item.getProductName(), item.getQuantity(), item.getUnitPrice()))
                .toList();
        return new OrderResponse(order.getId(), order.getCustomerEmail(), order.getStatus(),
                order.getTotalAmount(), order.getCreatedAt(), items);
    }
}
