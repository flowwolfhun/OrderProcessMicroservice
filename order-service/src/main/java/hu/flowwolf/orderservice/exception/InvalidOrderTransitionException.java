package hu.flowwolf.orderservice.exception;

import hu.flowwolf.orderservice.entity.OrderStatus;

public class InvalidOrderTransitionException extends RuntimeException {
    public InvalidOrderTransitionException(Long orderId, OrderStatus current, OrderStatus target) {
        super("Order " + orderId + " cannot move from " + current + " to " + target + ".");
    }
}
