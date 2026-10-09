package pl.sages.product.infrastructure.telemetry;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.instrumentation.annotations.WithSpan;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import pl.sages.product.infrastructure.distributedcache.HazelcastPrices;
import pl.sages.product.infrastructure.distributedcache.MoneySnapshot;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class TracedProductCache {
    private final HazelcastPrices cache;

    @WithSpan("product.cache.lookup")
    public Optional<MoneySnapshot> find(long productId) {
        var result = cache.get(productId);
        Span.current().setAttribute("cache.hit", result.isPresent());
        Span.current().setAttribute("cache.backend", cache.enabled() ? "hazelcast" : "disabled");
        return result;
    }
}
