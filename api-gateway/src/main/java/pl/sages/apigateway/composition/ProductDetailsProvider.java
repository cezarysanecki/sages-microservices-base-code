package pl.sages.apigateway.composition;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.net.URI;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class ProductDetailsProvider {
    private final ServiceHttpClient http;
    private final CompositionMapper mapper;
    private final ProductCache cache;
    private final Semaphore permits = new Semaphore(4, true);

    public ProductDetails get(URI address, long id, long deadline) {
        return get(address, id, deadline, null);
    }

    public ProductDetails get(URI address, long id, long deadline, String authorization) {
        boolean acquired = false;
        try {
            acquired =
                    permits.tryAcquire(
                            Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (!acquired) {
                return ProductDetails.unavailable(id);
            }
            var cached = cache.get(id);
            if (cached.isPresent()) {
                return cached.get();
            }
            if (address == null) {
                return ProductDetails.unavailable(id);
            }
            var response = http.get(address, "/v1/products/" + id, deadline, authorization);
            if (response.statusCode() == 404) {
                return new ProductDetails(id, null, null, null, "NOT_FOUND");
            }
            if (response.statusCode() != 200) {
                return ProductDetails.unavailable(id);
            }
            var product = mapper.readProduct(response.body());
            long price = Long.parseLong(product.price());
            if (product.id() != id
                    || price < 0
                    || !Set.of("PLN", "USD").contains(product.currency())) {
                return ProductDetails.unavailable(id);
            }
            var details = mapper.toProductDetails(id, product);
            cache.put(details);
            return details;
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
}
