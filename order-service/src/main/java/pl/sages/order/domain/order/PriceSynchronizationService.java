package pl.sages.order.domain.order;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.HashMap;
import lombok.extern.slf4j.Slf4j;
import pl.sages.order.domain.product.ProductCatalog;

@ApplicationScoped
@Slf4j
public class PriceSynchronizationService {
    private final OrderService orders;
    private final ProductCatalog products;

    @Inject
    public PriceSynchronizationService(OrderService orders, ProductCatalog products) {
        this.orders = orders;
        this.products = products;
    }

    public Result sync() {
        var snapshots = orders.openOrderProducts();
        long updated = 0;
        long skipped = 0;
        // HTTP happens outside any database transaction; reload the order before applying prices.
        for (var snapshot : snapshots) {
            var prices = new HashMap<Long, Price>();
            for (long productId : snapshot.productIds()) {
                var product = products.byId(productId);
                if (product.isEmpty()) {
                    skipped++;
                    continue;
                }
                prices.put(productId, new Price(product.get().price(), product.get().currency()));
            }
            if (orders.replacePrices(snapshot.orderId(), prices)) {
                updated++;
            }
        }
        log.info(
                "Price sync examined={} updated={} skipped={}", snapshots.size(), updated, skipped);
        return new Result(snapshots.size(), updated, skipped);
    }

    public record Result(long examinedOrders, long updatedOrders, long skippedProducts) {}
}
