package hu.flowwolf.orderservice;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class ProductApiStub implements AutoCloseable {
    private final Map<String, Response> responses = new ConcurrentHashMap<>();
    private final HttpServer server;

    ProductApiStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/products/", exchange -> {
            try (exchange) {
                Response response = responses.getOrDefault(exchange.getRequestURI().getPath(),
                        new Response(404, "{}", null));
                if (response.release() != null && !response.release().await(10, TimeUnit.SECONDS)) {
                    return;
                }
                byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(response.status(), body.length);
                exchange.getResponseBody().write(body);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void respond(long id, int status, String body) {
        responses.put("/products/" + id, new Response(status, body, null));
    }

    void holdResponse(long id, CountDownLatch release) {
        responses.put("/products/" + id, new Response(200, "{}", release));
    }

    void reset() {
        responses.clear();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private record Response(int status, String body, CountDownLatch release) {
    }
}
