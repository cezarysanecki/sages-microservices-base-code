package pl.sages.apigateway.composition;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@ApplicationScoped
public class CompositionService {
    private final ServiceHttpClient http;
    private final CompositionMapper mapper;
    private final ExecutorService tasks = Executors.newVirtualThreadPerTaskExecutor();
    private final ProductDetailsProvider provider;

    public CompositionService(
            ServiceHttpClient http, CompositionMapper mapper, ProductDetailsProvider products) {
        this.http = http;
        this.mapper = mapper;
        this.provider = products;
    }

    public CustomerDetails compose(long customerId) throws Exception {
        return compose(customerId, null);
    }

    public CustomerDetails compose(long customerId, String authorization) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500);
        var response =
                http.get(
                        http.address("order-service"),
                        "/orders/customer/" + customerId,
                        deadline,
                        authorization);
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Order service returned " + response.statusCode());
        }
        List<FullOrder> orders = mapper.readOrders(response.body());
        if (orders.size() > 100) {
            throw new IllegalArgumentException("At most 100 orders per request");
        }
        List<Long> ids =
                orders.stream()
                        .flatMap(order -> order.items().stream())
                        .map(Item::productId)
                        .distinct()
                        .toList();
        if (ids.size() > 100) {
            throw new IllegalArgumentException("At most 100 products per request");
        }
        URI productAddress;
        try {
            productAddress = http.address("product-service");
        } catch (Exception unavailable) {
            productAddress = null;
        }
        final URI address = productAddress;
        Map<Long, Future<ProductDetails>> pending = new LinkedHashMap<>();
        for (Long id : ids) {
            pending.put(id, tasks.submit(() -> provider.get(address, id, deadline, authorization)));
        }
        Map<Long, ProductDetails> products = new LinkedHashMap<>();
        for (var entry : pending.entrySet()) {
            try {
                products.put(
                        entry.getKey(),
                        entry.getValue()
                                .get(
                                        Math.max(1, deadline - System.nanoTime()),
                                        TimeUnit.NANOSECONDS));
            } catch (InterruptedException interrupted) {
                pending.values().forEach(task -> task.cancel(true));
                Thread.currentThread().interrupt();
                throw interrupted;
            } catch (Exception unavailable) {
                entry.getValue().cancel(true);
                products.put(entry.getKey(), ProductDetails.unavailable(entry.getKey()));
            }
        }
        return mapper.toCustomerDetails(customerId, orders, products);
    }

    @PreDestroy
    void shutdown() {
        tasks.shutdownNow();
    }
}
