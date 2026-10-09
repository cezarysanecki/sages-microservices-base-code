package pl.sages.product.domain.product;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import org.jmolecules.ddd.annotation.ValueObject;

@ValueObject
@Embeddable
public record ProductCategory(
        @Column(name = "category_name") String categoryName,
        @Column(name = "category_group") String categoryGroup) {}
