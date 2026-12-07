package hu.flowwolf.orderservice.service;

import hu.flowwolf.orderservice.client.ProductClient;
import hu.flowwolf.orderservice.dto.CreateOrderRequest;
import hu.flowwolf.orderservice.dto.OrderResponse;
import hu.flowwolf.orderservice.entity.OrderStatus;
import hu.flowwolf.orderservice.exception.InvalidOrderException;
import hu.flowwolf.orderservice.exception.UnknownProductException;
import hu.flowwolf.orderservice.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceTests {
    private static final String EMAIL = "customer@example.com";
    private static final CreateOrderRequest.Item FIRST_ITEM = new CreateOrderRequest.Item(1L, 3);
    private static final CreateOrderRequest.Item SECOND_ITEM = new CreateOrderRequest.Item(2L, 2);

    @Mock
    private OrderRepository orders;

    @Mock
    private ProductClient products;

    private OrderService service;

    @BeforeEach
    void setUp() {
        service = new OrderService(orders, products);
    }

    @Test
    void createsPendingOrderWithExactDecimalTotalAndProductSnapshots() {
        var firstPrice = new BigDecimal("0.10");
        var secondPrice = new BigDecimal("0.20");
        when(products.getProduct(1L)).thenReturn(new ProductClient.Product(1L, "Notebook", firstPrice));
        when(products.getProduct(2L)).thenReturn(new ProductClient.Product(2L, "Pencil", secondPrice));
        when(orders.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        OrderResponse order = service.create(new CreateOrderRequest(EMAIL, List.of(FIRST_ITEM, SECOND_ITEM)));

        assertThat(order.status()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.customerEmail()).isEqualTo(EMAIL);
        assertThat(order.totalAmount()).isEqualByComparingTo("0.70");
        assertThat(order.items()).containsExactly(
                new OrderResponse.Item(1L, "Notebook", 3, firstPrice),
                new OrderResponse.Item(2L, "Pencil", 2, secondPrice));
    }

    @Test
    void rejectsDuplicateProductsBeforeRequestingProductsOrSaving() {
        var duplicate = new CreateOrderRequest.Item(1L, 4);
        var request = new CreateOrderRequest(EMAIL, List.of(FIRST_ITEM, duplicate));

        assertThatThrownBy(() -> service.create(request))
                .isInstanceOf(InvalidOrderException.class)
                .hasMessageContaining("Duplicate product ID 1");
        verifyNoInteractions(products, orders);
    }

    @Test
    void doesNotSaveWhenALaterProductLookupFails() {
        when(products.getProduct(1L)).thenReturn(new ProductClient.Product(1L, "Notebook", BigDecimal.ONE));
        when(products.getProduct(2L)).thenThrow(new UnknownProductException(2L));
        var request = new CreateOrderRequest(EMAIL, List.of(FIRST_ITEM, SECOND_ITEM));

        assertThatThrownBy(() -> service.create(request))
                .isInstanceOf(UnknownProductException.class)
                .hasMessageContaining("Product 2");
        verifyNoInteractions(orders);
    }
}
