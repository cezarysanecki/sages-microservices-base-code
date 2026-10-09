package pl.sages.product.infrastructure.limits;

import io.quarkus.redis.datasource.RedisDataSource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import lombok.RequiredArgsConstructor;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class SharedLimit {
    private final RedisDataSource redis;

    public Decision check(String client) {
        String key = "training:rate-limit:products:" + client;
        long deadline = System.nanoTime() + Duration.ofMillis(500).toNanos();
        do {
            var result =
                    redis.withTransaction(
                            ds ->
                                    new State(
                                            ds.value(Long.class).get(key),
                                            ds.execute("PTTL", key).toLong()),
                            (state, tx) -> {
                                // GET and PTTL can observe different states. WATCH must settle that
                                // race first.
                                if (state.missing()) {
                                    tx.value(Long.class).psetex(key, 60_000, 1L);
                                } else if (state.valid() && state.count() < 5) {
                                    tx.value(Long.class).incr(key);
                                }
                                tx.key().pttl(key);
                            },
                            key);
            if (!result.discarded()) {
                State state = result.getPreTransactionResult();
                if (!state.valid()) {
                    throw new IllegalStateException("Invalid committed quota state");
                }
                long ttl = result.<Long>get(result.size() - 1);
                return new Decision(state.missing() || state.count() < 5, Math.max(1, ttl));
            }
        } while (System.nanoTime() < deadline);
        throw new IllegalStateException("Rate limit contention timeout");
    }

    private record State(Long count, long ttl) {
        boolean missing() {
            return count == null && ttl == -2;
        }

        boolean valid() {
            return missing() || count != null && count > 0 && ttl >= 0;
        }
    }

    public record Decision(boolean allowed, long retryAfterMillis) {}
}
