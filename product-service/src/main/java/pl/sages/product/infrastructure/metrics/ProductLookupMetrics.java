package pl.sages.product.infrastructure.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.NotFoundException;
import java.time.Duration;
import java.util.Map;
import java.util.function.Supplier;

@ApplicationScoped
public class ProductLookupMetrics {
    private final MeterRegistry registry;
    private final Timer operation;
    private final Map<String, Timer> sources;
    private final Map<String, Counter> cache;
    private final Map<String, Counter> outcomes;

    public ProductLookupMetrics(MeterRegistry registry) {
        this.registry = registry;
        operation = timer("products.lookup.duration", registry);
        sources =
                Map.of(
                        "cache",
                        timer("products.source.duration", registry, "source", "cache"),
                        "database",
                        timer("products.source.duration", registry, "source", "database"));
        cache =
                Map.of(
                        "hit",
                        registry.counter("products.cache.requests", "result", "hit"),
                        "miss",
                        registry.counter("products.cache.requests", "result", "miss"));
        outcomes =
                Map.of(
                        "success",
                        registry.counter("products.lookup.outcomes", "outcome", "success"),
                        "not_found",
                        registry.counter("products.lookup.outcomes", "outcome", "not_found"),
                        "error",
                        registry.counter("products.lookup.outcomes", "outcome", "error"));
    }

    private static Timer timer(String name, MeterRegistry registry, String... tags) {
        return Timer.builder(name)
                .tags(tags)
                .serviceLevelObjectives(
                        Duration.ofMillis(50),
                        Duration.ofMillis(100),
                        Duration.ofMillis(250),
                        Duration.ofMillis(500),
                        Duration.ofSeconds(1))
                .publishPercentileHistogram()
                .register(registry);
    }

    public <T> T operation(Supplier<T> task) {
        var sample = Timer.start(registry);
        try {
            T value = task.get();
            outcomes.get("success").increment();
            return value;
        } catch (NotFoundException missing) {
            outcomes.get("not_found").increment();
            throw missing;
        } catch (RuntimeException error) {
            outcomes.get("error").increment();
            throw error;
        } finally {
            sample.stop(operation);
        }
    }

    public <T> T source(String source, Supplier<T> task) {
        return sources.get(source).record(task);
    }

    public void cache(String result) {
        cache.get(result).increment();
    }
}
