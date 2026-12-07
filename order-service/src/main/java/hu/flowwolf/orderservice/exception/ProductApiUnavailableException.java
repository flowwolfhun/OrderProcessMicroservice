package hu.flowwolf.orderservice.exception;

public class ProductApiUnavailableException extends RuntimeException {
    public ProductApiUnavailableException(Throwable cause) {
        super("The product API is temporarily unavailable.", cause);
    }
}
