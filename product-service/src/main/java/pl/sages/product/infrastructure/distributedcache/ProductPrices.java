package pl.sages.product.infrastructure.distributedcache;

import io.micrometer.core.annotation.Counted;
import io.micrometer.core.annotation.Timed;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.NotFoundException;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import pl.sages.product.application.FindProduct;
import pl.sages.product.infrastructure.metrics.ProductLookupMetrics;
import pl.sages.product.infrastructure.telemetry.TracedProductCache;

@ApplicationScoped
public class ProductPrices {
    private final HazelcastPrices cache;
    private final TracedProductCache tracedCache;
    private final FindProduct products;
    private final ProductLookupMetrics metrics;
    private final int delay;
    private final LongAdder reads = new LongAdder();

    public ProductPrices(
            HazelcastPrices cache,
            FindProduct products,
            ProductLookupMetrics metrics,
            TracedProductCache tracedCache,
            @ConfigProperty(name = "training.price.source-delay-ms", defaultValue = "0")
                    int delay) {
        this.cache = cache;
        this.products = products;
        this.metrics = metrics;
        this.tracedCache = tracedCache;
        this.delay = delay;
    }

    @Counted("products.lookup.calls")
    @Timed("products.lookup.method.duration")
    public MoneySnapshot get(long id) {
        return metrics.operation(() -> lookup(id));
    }

    private MoneySnapshot lookup(long id) {
        var cached = metrics.source("cache", () -> tracedCache.find(id));
        if (cached.isPresent()) {
            metrics.cache("hit");
            return cached.get();
        }
        metrics.cache("miss");
        reads.increment();
        var product =
                metrics.source(
                        "database",
                        () -> {
                            if (delay > 0) {
                                try {
                                    Thread.sleep(delay);
                                } catch (InterruptedException interrupted) {
                                    Thread.currentThread().interrupt();
                                    throw new IllegalStateException(interrupted);
                                }
                            }
                            return products.byId(id).orElseThrow(NotFoundException::new);
                        });
        var result = new MoneySnapshot(id, product.price(), product.currency());
        cache.put(result);
        return result;
    }

    public Map<String, Object> stats() {
        return Map.of("databaseReads", reads.sum(), "cache", cache.stats());
    }
}
