package pl.sages.product.infrastructure;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.ArrayList;
import java.util.Random;
import net.datafaker.Faker;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import pl.sages.product.domain.product.Product;
import pl.sages.product.domain.product.ProductCategory;

@ApplicationScoped
public class ProductLoader {
    private final int count;

    @Inject
    public ProductLoader(
            @ConfigProperty(name = "products.seed.count", defaultValue = "9999") int count) {
        if (count < 0 || count > 100000) {
            throw new IllegalArgumentException("Seed count must be 0..100000");
        }
        this.count = count;
    }

    @Transactional
    void initialize(@Observes StartupEvent event) {
        if (Product.count() > 0) {
            return;
        }
        var faker = new Faker(new Random(1000));
        var products = new ArrayList<Product>();
        for (int index = 0; index < count; index++) {
            var p = new Product();
            p.setName(faker.commerce().productName());
            p.setDescription(faker.lorem().characters(10, 100));
            p.setPrice(faker.number().numberBetween(1L, 1000L));
            p.setCategory(
                    new ProductCategory(
                            faker.commerce().material(), faker.commerce().department()));
            products.add(p);
        }
        Product.persist(products);
    }
}
