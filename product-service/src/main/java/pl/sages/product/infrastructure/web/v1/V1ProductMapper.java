package pl.sages.product.infrastructure.web.v1;

import jakarta.enterprise.context.ApplicationScoped;
import pl.sages.product.application.FindProduct.ProductData;
import pl.sages.product.domain.product.ProductCategory;

@ApplicationScoped
public class V1ProductMapper {
    public ProductDto toDto(ProductData data) {
        return new ProductDto(
                data.id(),
                data.name(),
                data.description(),
                data.price(),
                data.currency(),
                data.category());
    }

    public record ProductDto(
            long id,
            String name,
            String description,
            String price,
            String currency,
            ProductCategory category) {}
}
