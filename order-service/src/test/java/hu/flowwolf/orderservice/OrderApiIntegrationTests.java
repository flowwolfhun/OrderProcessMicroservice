package hu.flowwolf.orderservice;

import com.jayway.jsonpath.JsonPath;
import hu.flowwolf.orderservice.dto.OrderResponse;
import hu.flowwolf.orderservice.repository.OrderRepository;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:orders-api-test",
        "product-api.read-timeout=1s"
})
@AutoConfigureMockMvc
@Import(OrderApiIntegrationTests.TestBeans.class)
class OrderApiIntegrationTests {
    private static final String ORDERS = "/api/orders";
    private static final String EMAIL = "customer@example.com";
    private static final String FIRST_ITEM = """
            {"productId": 1, "quantity": 3}
            """;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private OrderRepository orders;

    @Autowired
    private ProductApiStub products;

    @Autowired
    private OrderReadBarrier orderReadBarrier;

    @BeforeEach
    void resetFixtures() {
        orders.deleteAll();
        products.reset();
        stubProduct(1, "Notebook", "0.10");
        stubProduct(2, "Pencil", "0.20");
    }

    @Test
    void createsAnOrderWithSeveralProductsAndAnExactDecimalTotal() throws Exception {
        ResultActions created = create(validOrder(FIRST_ITEM + ", " + """
                {"productId": 2, "quantity": 2}
                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.customerEmail").value(EMAIL))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.totalAmount").value(0.70))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.items").value(hasSize(2)))
                .andExpect(jsonPath("$.items[0].productId").value(1))
                .andExpect(jsonPath("$.items[0].productName").value("Notebook"))
                .andExpect(jsonPath("$.items[0].quantity").value(3))
                .andExpect(jsonPath("$.items[0].unitPrice").value(0.10))
                .andExpect(jsonPath("$.items[1].productId").value(2))
                .andExpect(jsonPath("$.items[1].productName").value("Pencil"))
                .andExpect(jsonPath("$.items[1].quantity").value(2))
                .andExpect(jsonPath("$.items[1].unitPrice").value(0.20));

        long id = orderId(created.andReturn());
        created.andExpect(header().string(HttpHeaders.LOCATION, endsWith(ORDERS + "/" + id)));
    }

    @Test
    void persistsFractionalCentPricesAndTotalsExactly() throws Exception {
        stubProduct(1, "Notebook", "12345678901234567.125001");
        stubProduct(2, "Pencil", "0.000002");

        MvcResult created = create(validOrder(FIRST_ITEM + ", " + """
                {"productId": 2, "quantity": 2}
                """)).andExpect(status().isCreated()).andReturn();
        MvcResult reloaded = mvc.perform(get(ORDERS + "/{id}", orderId(created)))
                .andExpect(status().isOk()).andReturn();

        for (MvcResult result : List.of(created, reloaded)) {
            OrderResponse order = json.readValue(result.getResponse().getContentAsByteArray(), OrderResponse.class);
            assertThat(order.totalAmount()).isEqualByComparingTo("37037036703703701.375007");
            assertThat(order.items()).hasSize(2);
            assertThat(order.items().get(0).unitPrice()).isEqualByComparingTo("12345678901234567.125001");
            assertThat(order.items().get(1).unitPrice()).isEqualByComparingTo("0.000002");
        }
    }

    @Test
    void rejectsPricesThatWouldNeedRounding() throws Exception {
        stubProduct(1, "Notebook", "0.1234567");

        expectProblem(create(validOrder(FIRST_ITEM)), 503);
        assertThat(orders.count()).isZero();
    }

    @Test
    void retrievesTheSavedOrderWithItsOriginalProductSnapshots() throws Exception {
        long originalId = createPendingOrder();
        stubProduct(1, "Updated notebook", "1.25");

        create(validOrder(FIRST_ITEM))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.items[0].productName").value("Updated notebook"))
                .andExpect(jsonPath("$.items[0].unitPrice").value(1.25))
                .andExpect(jsonPath("$.totalAmount").value(3.75));

        mvc.perform(get(ORDERS + "/{id}", originalId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(originalId))
                .andExpect(jsonPath("$.customerEmail").value(EMAIL))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.totalAmount").value(0.30))
                .andExpect(jsonPath("$.items").value(hasSize(1)))
                .andExpect(jsonPath("$.items[0].productId").value(1))
                .andExpect(jsonPath("$.items[0].productName").value("Notebook"))
                .andExpect(jsonPath("$.items[0].quantity").value(3))
                .andExpect(jsonPath("$.items[0].unitPrice").value(0.10));
    }

    @Test
    void rejectsDuplicateProducts() throws Exception {
        expectProblem(create(validOrder(FIRST_ITEM + ", " + FIRST_ITEM)), 400)
                .andExpect(jsonPath("$.detail").value(containsString("Duplicate product ID 1")));
        assertThat(orders.count()).isZero();
    }

    @Test
    void returnsBadRequestForAnUnknownProductWithoutPersistingAnIncompleteOrder() throws Exception {
        expectProblem(create(validOrder(FIRST_ITEM + ", " + """
                {"productId": 99, "quantity": 1}
                """)), 400)
                .andExpect(jsonPath("$.detail").value(containsString("Product 99")));
        assertThat(orders.count()).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"upstream error, 502, {}", "malformed upstream JSON, 200, {invalid"})
    void returnsServiceUnavailableWithoutPersistingAnIncompleteOrder(
            String description, int upstreamStatus, String upstreamBody) throws Exception {
        products.respond(99, upstreamStatus, upstreamBody);

        expectProblem(create(validOrder(FIRST_ITEM + ", " + """
                {"productId": 99, "quantity": 1}
                """)), 503)
                .andExpect(jsonPath("$.detail").value("The product API is temporarily unavailable."));
        assertThat(orders.count()).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidOrders")
    void rejectsInvalidOrderFields(String description, String body, String invalidField) throws Exception {
        expectProblem(create(body), 400)
                .andExpect(jsonPath("$.errors[*].field").value(hasItem(invalidField)));
        assertThat(orders.count()).isZero();
    }

    @Test
    void returnsServiceUnavailableOnReadTimeoutWithoutPersistingAnIncompleteOrder() throws Exception {
        var release = new CountDownLatch(1);
        products.holdResponse(99, release);
        try {
            MvcResult result = expectProblem(create(validOrder(FIRST_ITEM + ", " + """
                    {"productId": 99, "quantity": 1}
                    """)), 503).andReturn();

            assertThat(result.getResolvedException()).hasRootCauseInstanceOf(SocketTimeoutException.class);
            assertThat(orders.count()).isZero();
        } finally {
            release.countDown();
        }
    }

    private static Stream<Arguments> invalidOrders() {
        return Stream.of(
                Arguments.of("missing email", """
                        {"items": [%s]}
                        """.formatted(FIRST_ITEM), "customerEmail"),
                Arguments.of("blank email", orderWithEmail(" ", FIRST_ITEM), "customerEmail"),
                Arguments.of("invalid email", orderWithEmail("invalid-address", FIRST_ITEM), "customerEmail"),
                Arguments.of("missing items", """
                        {"customerEmail": "%s"}
                        """.formatted(EMAIL), "items"),
                Arguments.of("empty items", validOrder(""), "items"),
                Arguments.of("zero quantity", validOrder("""
                        {"productId": 1, "quantity": 0}
                        """), "items[0].quantity"),
                Arguments.of("negative quantity", validOrder("""
                        {"productId": 1, "quantity": -1}
                        """), "items[0].quantity"),
                Arguments.of("zero product ID", validOrder("""
                        {"productId": 0, "quantity": 1}
                        """), "items[0].productId"),
                Arguments.of("negative product ID", validOrder("""
                        {"productId": -1, "quantity": 1}
                        """), "items[0].productId"),
                Arguments.of("missing product ID", validOrder("""
                        {"quantity": 1}
                        """), "items[0].productId"),
                Arguments.of("missing quantity in second item", validOrder(FIRST_ITEM + ", " + """
                        {"productId": 2}
                        """), "items[1].quantity"),
                Arguments.of("null nested item", validOrder("null"), "items[0]"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"productId\": 1, \"quantity\": 1.5}",
            "{\"productId\": 1.5, \"quantity\": 1}",
            "{\"productId\": 1, \"quantity\": \"1\"}",
            "{\"productId\": \"1\", \"quantity\": 1}"
    })
    void rejectsProductIdsAndQuantitiesThatAreNotJsonIntegers(String item) throws Exception {
        expectProblem(create(validOrder(item)), 400);
        assertThat(orders.count()).isZero();
    }

    @Test
    void returnsNotFoundForAnUnknownOrder() throws Exception {
        expectProblem(mvc.perform(get(ORDERS + "/{id}", 999)), 404)
                .andExpect(jsonPath("$.detail").value(containsString("Order 999")));
    }

    @Test
    void listsAllOrdersAndFiltersByStatus() throws Exception {
        long pending = createPendingOrder();
        long confirmed = createPendingOrder();
        long cancelled = createPendingOrder();
        transition(confirmed, "confirm").andExpect(status().isOk());
        transition(cancelled, "cancel").andExpect(status().isOk());

        mvc.perform(get(ORDERS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(hasSize(3)))
                .andExpect(jsonPath("$[*].status").value(contains("PENDING", "CONFIRMED", "CANCELLED")))
                .andExpect(jsonPath("$[0].items[0].productName").value("Notebook"));
        assertFilteredOrder("PENDING", pending);
        assertFilteredOrder("CONFIRMED", confirmed);
        assertFilteredOrder("CANCELLED", cancelled);
    }

    @Test
    void rejectsAnInvalidStatusFilter() throws Exception {
        expectProblem(mvc.perform(get(ORDERS).param("status", "UNKNOWN")), 400);
    }

    @ParameterizedTest
    @CsvSource({"confirm, CONFIRMED", "cancel, CANCELLED"})
    void movesAPendingOrderToATerminalStatus(String action, String terminalStatus) throws Exception {
        long id = createPendingOrder();

        transition(id, action)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.status").value(terminalStatus))
                .andExpect(jsonPath("$.items[0].productName").value("Notebook"));
        mvc.perform(get(ORDERS + "/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(terminalStatus));
    }

    @ParameterizedTest
    @CsvSource({
            "confirm, CONFIRMED, confirm",
            "confirm, CONFIRMED, cancel",
            "cancel, CANCELLED, confirm",
            "cancel, CANCELLED, cancel"
    })
    void rejectsTransitionsFromATerminalStatus(String initialAction, String terminalStatus, String nextAction)
            throws Exception {
        long id = createPendingOrder();
        transition(id, initialAction).andExpect(status().isOk());

        expectProblem(transition(id, nextAction), 409)
                .andExpect(jsonPath("$.detail").value(containsString("from " + terminalStatus)));
        mvc.perform(get(ORDERS + "/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(terminalStatus));
    }

    @Test
    void commitsOnlyOneOfTwoCompetingTransitionsThatBothReadThePendingOrder() throws Exception {
        long id = createPendingOrder();
        orderReadBarrier.arm(id);
        MvcResult confirmResult;
        MvcResult cancelResult;
        try (var executor = Executors.newFixedThreadPool(2)) {
            var confirm = executor.submit(() -> transition(id, "confirm").andReturn());
            var cancel = executor.submit(() -> transition(id, "cancel").andReturn());
            confirmResult = confirm.get(20, TimeUnit.SECONDS);
            cancelResult = cancel.get(20, TimeUnit.SECONDS);
        } finally {
            orderReadBarrier.disarm();
        }

        int confirmStatus = confirmResult.getResponse().getStatus();
        int cancelStatus = cancelResult.getResponse().getStatus();
        assertThat(new int[]{confirmStatus, cancelStatus}).containsExactlyInAnyOrder(200, 409);

        boolean confirmed = confirmStatus == 200;
        String winningStatus = confirmed ? "CONFIRMED" : "CANCELLED";
        MvcResult winner = confirmed ? confirmResult : cancelResult;
        MvcResult loser = confirmed ? cancelResult : confirmResult;
        jsonPath("$.status").value(winningStatus).match(winner);
        content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON).match(loser);
        jsonPath("$.status").value(409).match(loser);
        jsonPath("$.detail").value("The order status changed concurrently.").match(loser);
        mvc.perform(get(ORDERS + "/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(winningStatus));
    }

    private void assertFilteredOrder(String filter, long id) throws Exception {
        mvc.perform(get(ORDERS).param("status", filter))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].status").value(filter));
    }

    private void stubProduct(long id, String title, String price) {
        products.respond(id, 200, """
                {"id": %d, "title": "%s", "price": %s, "category": "stationery"}
                """.formatted(id, title, price));
    }

    private static ResultActions expectProblem(ResultActions response, int statusCode) throws Exception {
        return response.andExpect(status().is(statusCode))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(statusCode))
                .andExpect(jsonPath("$.detail").isNotEmpty());
    }

    private ResultActions create(String body) throws Exception {
        return mvc.perform(post(ORDERS).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions transition(long id, String action) throws Exception {
        return mvc.perform(patch(ORDERS + "/{id}/{action}", id, action));
    }

    private long createPendingOrder() throws Exception {
        return orderId(create(validOrder(FIRST_ITEM))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn());
    }

    private static long orderId(MvcResult result) throws Exception {
        return JsonPath.parse(result.getResponse().getContentAsString()).read("$.id", Long.class);
    }

    private static String validOrder(String items) {
        return orderWithEmail(EMAIL, items);
    }

    private static String orderWithEmail(String email, String items) {
        return """
                {"customerEmail": "%s", "items": [%s]}
                """.formatted(email, items);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestBeans {
        @Bean
        ProductApiStub productApiStub() throws IOException {
            return new ProductApiStub();
        }

        @Bean
        DynamicPropertyRegistrar productApiProperties(ProductApiStub stub) {
            return properties -> properties.add("product-api.base-url", stub::baseUrl);
        }

        @Bean
        static OrderReadBarrier orderReadBarrier() {
            return new OrderReadBarrier();
        }
    }

    static class OrderReadBarrier implements BeanPostProcessor {
        private volatile Race race;

        void arm(long orderId) {
            race = new Race(orderId, new CyclicBarrier(2));
        }

        void disarm() {
            race = null;
        }

        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if (!(bean instanceof OrderRepository)) {
                return bean;
            }
            // Let both requests finish their real database reads before either can update the order.
            var proxy = new ProxyFactory(bean);
            proxy.addAdvice((MethodInterceptor) invocation -> {
                Object result = invocation.proceed();
                Race current = race;
                if (current != null && invocation.getMethod().getName().equals("findById")
                        && Long.valueOf(current.orderId()).equals(invocation.getArguments()[0])) {
                    current.barrier().await(10, TimeUnit.SECONDS);
                }
                return result;
            });
            return proxy.getProxy();
        }

        private record Race(long orderId, CyclicBarrier barrier) {
        }
    }
}
