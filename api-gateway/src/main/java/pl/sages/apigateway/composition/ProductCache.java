package pl.sages.apigateway.composition;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.redis.datasource.RedisDataSource;
import io.quarkus.redis.datasource.value.ValueCommands;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.ServiceUnavailableException;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
@Slf4j
public class ProductCache {
    private final RedisDataSource redis;
    private final ValueCommands<String, String> values;
    private final ObjectMapper json;
    private final AtomicBoolean enabled;
    private final AtomicLong unavailableUntil = new AtomicLong();
    private final long ttl;

    public ProductCache(
            RedisDataSource redis,
            ObjectMapper json,
            @ConfigProperty(name = "product.cache.enabled") boolean enabled,
            @ConfigProperty(name = "product.cache.ttl-seconds") long ttl) {
        this.redis = redis;
        this.values = redis.value(String.class);
        this.json = json;
        this.enabled = new AtomicBoolean(enabled);
        this.ttl = ttl;
        if (ttl <= 0) {
            throw new IllegalArgumentException("Cache TTL must be positive");
        }
    }

    private boolean usable() {
        return enabled.get() && System.nanoTime() > unavailableUntil.get();
    }

    private static String key(long id) {
        return "products:v1:" + id;
    }

    public Optional<ProductDetails> get(long id) {
        if (!usable()) {
            return Optional.empty();
        }
        try {
            String value = values.get(key(id));
            if (value == null) {
                return Optional.empty();
            }
            var product = json.readValue(value, ProductDetails.class);
            if (product.productId() != id
                    || !product.status().equals("AVAILABLE")
                    || Long.parseLong(product.price()) < 0) {
                redis.key().del(key(id));
                return Optional.empty();
            }
            return Optional.of(product);
        } catch (Exception unavailable) {
            failed();
            return Optional.empty();
        }
    }

    public void put(ProductDetails product) {
        if (!usable() || !product.status().equals("AVAILABLE")) {
            return;
        }
        try {
            values.setex(key(product.productId()), ttl, json.writeValueAsString(product));
        } catch (Exception unavailable) {
            failed();
        }
    }

    public void invalidate(long id) {
        try {
            redis.key().del(key(id));
        } catch (Exception unavailable) {
            failed();
            throw new ServiceUnavailableException("Cache invalidation failed");
        }
    }

    private void failed() {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        if (unavailableUntil.getAndSet(until) < System.nanoTime()) {
            log.warn("Product cache unavailable; bypassing Redis temporarily");
        }
    }

    public void enabled(boolean value) {
        enabled.set(value);
        unavailableUntil.set(0);
    }
}
