package hu.flowwolf.orderservice.exception;

public class UnknownProductException extends RuntimeException {
    public UnknownProductException(Long productId) {
        super("Product " + productId + " does not exist.");
    }
}
