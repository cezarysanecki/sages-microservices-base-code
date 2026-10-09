package pl.sages.product.infrastructure.distributedcache;

import java.util.Set;

/**
 * A transport contract, not a shared domain entity. JSON and JDK types cross the cache boundary.
 */
public record MoneySnapshot(long productId, String value, String currency) {
    public MoneySnapshot {
        if (productId <= 0
                || value == null
                || Long.parseLong(value) < 0
                || !Set.of("PLN", "USD").contains(currency)) {
            throw new IllegalArgumentException("Invalid product money");
        }
    }
}
