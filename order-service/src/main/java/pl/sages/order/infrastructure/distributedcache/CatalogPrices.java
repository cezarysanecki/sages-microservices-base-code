package pl.sages.order.infrastructure.distributedcache;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.ServiceUnavailableException;
import jakarta.ws.rs.WebApplicationException;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import org.eclipse.microprofile.rest.client.inject.RestClient;

@ApplicationScoped
public class CatalogPrices {
    private final HazelcastPrices cache;
    private final ProductPriceClient products;
    private final LongAdder calls = new LongAdder();

    public CatalogPrices(HazelcastPrices cache, @RestClient ProductPriceClient products) {
        this.cache = cache;
        this.products = products;
    }

    public MoneySnapshot get(long id) {
        var cached = cache.get(id);
        if (cached.isPresent()) {
            return cached.get();
        }
        calls.increment();
        MoneySnapshot result;
        try {
            result = products.get(id);
        } catch (WebApplicationException failure) {
            if (failure.getResponse().getStatus() == 404) {
                throw new NotFoundException();
            }
            throw new ServiceUnavailableException("Product source unavailable", 1L, failure);
        } catch (RuntimeException failure) {
            throw new ServiceUnavailableException("Product source unavailable", 1L, failure);
        }
        if (result.productId() != id) {
            throw new ServiceUnavailableException("Product contract mismatch");
        }
        cache.put(result);
        return result;
    }

    public Map<String, Object> stats() {
        return Map.of("sourceCalls", calls.sum(), "cache", cache.stats());
    }
}
