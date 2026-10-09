package pl.sages.product.application;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;
import java.util.Optional;
import pl.sages.product.domain.product.Product;
import pl.sages.product.domain.product.ProductCategory;

@ApplicationScoped
public class FindProduct {
    @Transactional
    public Optional<ProductData> byId(long id) {
        Product product = Product.findById(id);
        return product == null
                ? Optional.empty()
                : Optional.of(
                        new ProductData(
                                product.id,
                                product.getName(),
                                product.getDescription(),
                                Long.toString(product.getPrice()),
                                product.getCurrency(),
                                product.getCategory()));
    }

    public record ProductData(
            long id,
            String name,
            String description,
            String price,
            String currency,
            ProductCategory category) {}
}
