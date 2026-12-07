# Order Service

Order Service creates and retrieves purchase orders, then confirms or cancels pending orders. On creation it looks up each product in DummyJSON and stores its name and unit price with the order.

## Stack and prerequisites

The service uses Java 21, Spring Boot 4.2, Spring MVC, Spring Data JPA with Hibernate, Bean Validation, H2, and Maven. Install a JDK 21 and point `JAVA_HOME` to it. The Maven Wrapper pins Maven 3.10.2. The first build may need internet access to download Maven and dependencies.

## Build, test, and run

From the Git repository root on Linux, macOS, or Git Bash:

~~~sh
cd order-service
sh ./mvnw clean verify
java -jar target/order-service-0.0.1-SNAPSHOT.jar
~~~

From the Git repository root on Windows PowerShell:

~~~powershell
Set-Location order-service
.\mvnw.cmd clean verify
java -jar target/order-service-0.0.1-SNAPSHOT.jar
~~~

From `order-service`, use `sh ./mvnw spring-boot:run` or `.\mvnw.cmd spring-boot:run` to run directly with Maven. With an installed Maven, use `mvn clean verify` and `mvn spring-boot:run`. The app listens on `http://localhost:8080` by default.

To run just the tests from `order-service`, run `sh ./mvnw test`, `.\mvnw.cmd test`, or `mvn test`. The tests use mocks or a local product catalog stub and require no live DummyJSON access.

## Product API configuration

The service calls `GET {base-url}/products/{id}`. Override these Spring Boot properties through application configuration or command-line arguments.

| Property | Default |
| --- | --- |
| `product-api.base-url` | `https://dummyjson.com` |
| `product-api.connect-timeout` | `2s` |
| `product-api.read-timeout` | `3s` |

For example, to use a compatible local catalog:

~~~sh
java -jar target/order-service-0.0.1-SNAPSHOT.jar --product-api.base-url=http://localhost:8081
~~~

## REST API

| Method and path | Success |
| --- | --- |
| `POST /api/orders` | `201 Created` with the order and a `Location` header for its URL |
| `GET /api/orders` | `200 OK` with all orders. Filter with the `status` query parameter using `PENDING`, `CONFIRMED`, or `CANCELLED`. |
| `GET /api/orders/{id}` | `200 OK` with the order |
| `PATCH /api/orders/{id}/confirm` | `200 OK` with the updated order |
| `PATCH /api/orders/{id}/cancel` | `200 OK` with the updated order |

Send this example body to `POST /api/orders` with `Content-Type: application/json`.

~~~json
{
  "customerEmail": "customer@example.com",
  "items": [
    {"productId": 1, "quantity": 3},
    {"productId": 2, "quantity": 2}
  ]
}
~~~

An order needs a valid customer email and at least one item. Product IDs and quantities must be positive JSON integers within the Java `long` and `int` ranges respectively. Each product ID may appear only once. New orders start in `PENDING` and can move to `CONFIRMED` or `CANCELLED`. Both destination states are terminal.

### Errors

Errors use `application/problem+json` with a numeric `status`, a short `title`, and a human-readable `detail`. Field validation errors also include an `errors` array with `field` and `message` for each violation.

| Status | Meaning |
| --- | --- |
| `400 Bad Request` | Invalid request or unknown product |
| `404 Not Found` | Unknown order |
| `409 Conflict` | Invalid or competing status transition |
| `503 Service Unavailable` | The catalog is unavailable or returned invalid product data |
| `500 Internal Server Error` | Unexpected server failure |

## Persistence and monetary precision

H2 runs in memory. The schema is recreated on startup, and orders are lost when the application stops. Each application instance has its own database.

Product lookups finish before the database transaction starts. A failed lookup leaves no order or items in the database. A successful creation saves the order and all item snapshots in one repository transaction. Reads map their responses within read-only transactions. Confirm and cancel use transactional JPA dirty checking and a version column for optimistic locking. If two requests try to change the same pending order, one commits and the competing request receives `409 Conflict`.

Prices and totals use exact `BigDecimal` arithmetic. The total is the sum of each snapshotted unit price multiplied by its quantity. Unit prices allow up to 17 integer digits and 6 fractional digits (`DECIMAL(23,6)`). Order totals allow up to 36 integer digits and 6 fractional digits (`DECIMAL(42,6)`). Trailing zeros do not consume additional fractional precision. A catalog price that requires more precision results in `503` and prevents order creation. Monetary values are never rounded.

