package pl.sages.product.infrastructure.distributedcache;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hazelcast.client.HazelcastClient;
import com.hazelcast.client.config.ClientConfig;
import com.hazelcast.client.config.ClientConnectionStrategyConfig.ReconnectMode;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.ServiceUnavailableException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class HazelcastPrices {
    private final ObjectMapper json;
    private final boolean enabled;
    private final boolean clearEnabled;
    private final String addresses;
    private final String cluster;
    private final int ttl;
    private final int timeout;
    private final LongAdder hits = new LongAdder();
    private final LongAdder misses = new LongAdder();
    private final LongAdder failures = new LongAdder();
    private final ReentrantLock clientLock = new ReentrantLock(true);
    private HazelcastInstance client;
    private IMap<Long, String> prices;

    public HazelcastPrices(
            ObjectMapper json,
            @ConfigProperty(name = "training.cache.enabled") boolean enabled,
            @ConfigProperty(name = "training.cache.addresses") String addresses,
            @ConfigProperty(name = "training.cache.cluster") String cluster,
            @ConfigProperty(name = "training.cache.ttl-seconds") int ttl,
            @ConfigProperty(name = "training.cache.operation-ms") int timeout,
            @ConfigProperty(name = "training.cache.clear-enabled") boolean clearEnabled) {
        this.json = json;
        this.enabled = enabled;
        this.addresses = addresses;
        this.cluster = cluster;
        this.ttl = ttl;
        this.timeout = timeout;
        this.clearEnabled = clearEnabled;
    }

    public boolean enabled() {
        return enabled;
    }

    private IMap<Long, String> map() throws InterruptedException {
        if (!clientLock.tryLock(timeout, TimeUnit.MILLISECONDS)) {
            throw new ServiceUnavailableException("Distributed cache initialization busy", 1L);
        }
        try {
            if (prices != null) {
                return prices;
            }
            var config = new ClientConfig();
            config.setClusterName(cluster);
            config.getNetworkConfig()
                    .setSmartRouting(false)
                    .setConnectionTimeout(1000)
                    .addAddress(addresses.split(","));
            config.getConnectionStrategyConfig()
                    .setReconnectMode(ReconnectMode.ASYNC)
                    .getConnectionRetryConfig()
                    .setClusterConnectTimeoutMillis(3000);
            config.setProperty("hazelcast.client.invocation.timeout.seconds", "1");
            config.setProperty("hazelcast.client.heartbeat.interval", "1000");
            config.setProperty("hazelcast.client.heartbeat.timeout", "3000");
            config.setProperty("hazelcast.client.max.concurrent.invocations", "128");
            config.setProperty("hazelcast.client.invocation.backoff.timeout.millis", "-1");
            config.setProperty("hazelcast.client.event.thread.count", "2");
            config.setProperty("hazelcast.client.io.input.thread.count", "1");
            config.setProperty("hazelcast.client.io.output.thread.count", "1");
            client = HazelcastClient.newHazelcastClient(config);
            prices = client.getMap("product-prices");
            return prices;
        } finally {
            clientLock.unlock();
        }
    }

    private <T> T await(CompletionStage<T> action) throws Exception {
        var future = action.toCompletableFuture();
        try {
            return future.get(timeout, TimeUnit.MILLISECONDS);
        } catch (Exception failure) {
            future.cancel(true);
            throw failure;
        }
    }

    public Optional<MoneySnapshot> get(long id) {
        if (!enabled) {
            return Optional.empty();
        }
        try {
            String value = await(map().getAsync(id));
            if (value == null) {
                misses.increment();
                return Optional.empty();
            }
            var price = json.readValue(value, MoneySnapshot.class);
            if (price.productId() != id) {
                throw new IllegalStateException("Cache key differs from value");
            }
            hits.increment();
            return Optional.of(price);
        } catch (Exception failure) {
            throw unavailable(failure);
        }
    }

    public void put(MoneySnapshot price) {
        if (!enabled) {
            return;
        }
        try {
            await(
                    map().putAsync(
                                    price.productId(),
                                    json.writeValueAsString(price),
                                    ttl,
                                    TimeUnit.SECONDS));
        } catch (Exception failure) {
            throw unavailable(failure);
        }
    }

    public void invalidate(long id) {
        if (!enabled) {
            return;
        }
        try {
            await(map().removeAsync(id));
        } catch (Exception failure) {
            throw unavailable(failure);
        }
    }

    public void clearForLab() {
        if (!clearEnabled) {
            throw new NotFoundException();
        }
        if (!enabled) {
            throw new ServiceUnavailableException("Enable Hazelcast first");
        }
        // Clear runs in the laboratory only. Invocation retries have a finite limit.
        try {
            map().clear();
        } catch (Exception failure) {
            throw unavailable(failure);
        }
    }

    private ServiceUnavailableException unavailable(Exception failure) {
        if (failure instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        failures.increment();
        return new ServiceUnavailableException("Distributed price cache unavailable", 1L, failure);
    }

    public Map<String, Long> stats() {
        return Map.of("hits", hits.sum(), "misses", misses.sum(), "failures", failures.sum());
    }

    @PreDestroy
    void close() {
        // Shutdown waits for initialization so that a new client cannot be leaked.
        clientLock.lock();
        try {
            if (client != null) {
                client.shutdown();
            }
        } finally {
            clientLock.unlock();
        }
    }
}
