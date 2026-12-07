package hu.flowwolf.orderservice.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import hu.flowwolf.orderservice.MoneyPrecision;
import hu.flowwolf.orderservice.exception.ProductApiUnavailableException;
import hu.flowwolf.orderservice.exception.UnknownProductException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;

@Component
public class ProductClient {
    private final RestClient restClient;

    public ProductClient(@Value("${product-api.base-url}") String baseUrl,
                         @Value("${product-api.connect-timeout}") Duration connectTimeout,
                         @Value("${product-api.read-timeout}") Duration readTimeout) {
        var requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    public Product getProduct(Long productId) {
        try {
            Product product = restClient.get()
                    .uri("/products/{id}", productId)
                    .retrieve()
                    .body(Product.class);

            if (product == null || !productId.equals(product.id()) || product.title() == null
                    || product.title().isBlank() || product.title().length() > 255 || product.price() == null
                    || product.price().signum() < 0) {
                throw new RestClientException("Invalid product data for product " + productId);
            }

            BigDecimal price = product.price().stripTrailingZeros();
            if (price.scale() > MoneyPrecision.SCALE
                    || (long) price.precision() - price.scale()
                    > MoneyPrecision.UNIT_PRICE_PRECISION - MoneyPrecision.SCALE) {
                throw new RestClientException("Price exceeds supported precision or scale for product " + productId);
            }
            return new Product(product.id(), product.title(),
                    price.setScale(MoneyPrecision.SCALE, RoundingMode.UNNECESSARY));
        } catch (HttpClientErrorException.NotFound exception) {
            throw new UnknownProductException(productId);
        } catch (RestClientException | ArithmeticException exception) {
            throw new ProductApiUnavailableException(exception);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Product(Long id, String title, BigDecimal price) {
    }
}
