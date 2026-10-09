package pl.sages.order.infrastructure.http.product;

import io.smallrye.faulttolerance.api.CircuitBreakerName;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.faulttolerance.CircuitBreaker;
import org.eclipse.microprofile.faulttolerance.Fallback;
import org.eclipse.microprofile.faulttolerance.Retry;
import org.eclipse.microprofile.faulttolerance.Timeout;
import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import pl.sages.order.domain.product.ProductCatalog;

@ApplicationScoped
@Slf4j
public class ProductLookup implements ProductCatalog {
    private final ProductApi api;
    private final AtomicLong fallbacks = new AtomicLong();

    @Inject
    public ProductLookup(@RestClient ProductApi api) {
        this.api = api;
    }

    @Override
    @Retry(
            maxRetries = 2,
            delay = 50,
            jitter = 0,
            maxDuration = 4000,
            abortOn = {
                PermanentFailure.class,
                IllegalArgumentException.class,
                CircuitBreakerOpenException.class
            })
    @Timeout(500)
    @CircuitBreaker(
            requestVolumeThreshold = 6,
            failureRatio = 1,
            delay = 1000,
            successThreshold = 1,
            skipOn = {PermanentFailure.class, IllegalArgumentException.class})
    @CircuitBreakerName("product-lookup")
    @Fallback(fallbackMethod = "fallback")
    public Optional<ProductPrice> byId(long id) {
        try {
            var product = api.get(id);
            return Optional.of(
                    new ProductPrice(
                            product.id(), Long.parseLong(product.price()), product.currency()));
        } catch (WebApplicationException error) {
            if (error.getResponse().getStatus() == 404) {
                return Optional.empty();
            }
            if (error.getResponse().getStatus() < 500) {
                throw new PermanentFailure(error);
            }
            throw error;
        }
    }

    public Optional<ProductPrice> fallback(long id) {
        fallbacks.incrementAndGet();
        log.warn("Product lookup fallback productId={}", id);
        return Optional.empty();
    }

    public long fallbackCount() {
        return fallbacks.get();
    }

    public static class PermanentFailure extends RuntimeException {
        public PermanentFailure(Throwable cause) {
            super(cause);
        }
    }
}
