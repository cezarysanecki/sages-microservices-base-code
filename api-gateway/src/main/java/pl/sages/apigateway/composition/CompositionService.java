package pl.sages.apigateway.composition;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class CompositionService {
    private final ServiceHttpClient http;
    private final CompositionMapper mapper;
    private final ExecutorService tasks = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore permits = new Semaphore(4, true);

    public CustomerDetails compose(long customerId) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500);
        var response =
                http.get(http.address("order-service"), "/orders/customer/" + customerId, deadline);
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
            pending.put(id, tasks.submit(() -> product(address, id, deadline)));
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

    public ProductDetails product(URI address, long id, long deadline) {
        boolean acquired = false;
        try {
            if (address == null) {
                return ProductDetails.unavailable(id);
            }
            acquired =
                    permits.tryAcquire(
                            Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (!acquired) {
                throw new TimeoutException();
            }
            var response = http.get(address, "/v1/products/" + id, deadline);
            if (response.statusCode() == 404) {
                return new ProductDetails(id, null, null, null, "NOT_FOUND");
            }
            if (response.statusCode() != 200) {
                return ProductDetails.unavailable(id);
            }
            ProductTransport product = mapper.readProduct(response.body());
            Long.parseLong(product.price());
            return mapper.toProductDetails(id, product);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return ProductDetails.unavailable(id);
        } catch (Exception unavailable) {
            return ProductDetails.unavailable(id);
        } finally {
            if (acquired) {
                permits.release();
            }
        }
    }

    @PreDestroy
    void shutdown() {
        tasks.shutdownNow();
    }
}
