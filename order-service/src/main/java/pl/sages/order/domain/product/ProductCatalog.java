package pl.sages.order.domain.product;

import java.util.Optional;

public interface ProductCatalog {
    Optional<ProductPrice> byId(long id);

    record ProductPrice(long id, long price, String currency) {
        public ProductPrice {
            if (id <= 0 || price < 0 || !("PLN".equals(currency) || "USD".equals(currency))) {
                throw new IllegalArgumentException("Invalid catalog price");
            }
        }
    }
}
