package pl.sages.product.infrastructure.distributedcache;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.NotFoundException;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import pl.sages.product.application.FindProduct;

@ApplicationScoped
public class ProductPrices {
    private final HazelcastPrices cache;
    private final FindProduct products;
    private final int delay;
    private final LongAdder reads = new LongAdder();

    public ProductPrices(
            HazelcastPrices cache,
            FindProduct products,
            @ConfigProperty(name = "training.price.source-delay-ms", defaultValue = "0")
                    int delay) {
        this.cache = cache;
        this.products = products;
        this.delay = delay;
    }

    public MoneySnapshot get(long id) {
        var cached = cache.get(id);
        if (cached.isPresent()) {
            return cached.get();
        }
        reads.increment();
        if (delay > 0) {
            try {
                Thread.sleep(delay);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
        var product = products.byId(id).orElseThrow(NotFoundException::new);
        var result = new MoneySnapshot(id, product.price(), product.currency());
        cache.put(result);
        return result;
    }

    public Map<String, Object> stats() {
        return Map.of("databaseReads", reads.sum(), "cache", cache.stats());
    }
}
