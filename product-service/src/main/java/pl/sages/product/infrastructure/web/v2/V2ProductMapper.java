package pl.sages.product.infrastructure.web.v2;

import jakarta.enterprise.context.ApplicationScoped;
import pl.sages.product.application.FindProduct.ProductData;
import pl.sages.product.domain.product.ProductCategory;

@ApplicationScoped
public class V2ProductMapper {
    public ProductDto toDto(ProductData data) {
        return new ProductDto(
                data.id(),
                data.name(),
                data.description(),
                new Money(data.price(), data.currency()),
                data.category());
    }

    public record ProductDto(
            long id, String name, String description, Money money, ProductCategory category) {}

    public record Money(String amount, String currency) {}
}
