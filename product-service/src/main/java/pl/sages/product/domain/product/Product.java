package pl.sages.product.domain.product;

import io.quarkus.hibernate.orm.panache.PanacheEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldNameConstants;
import org.jmolecules.ddd.annotation.AggregateRoot;

@AggregateRoot
@Entity
@Table(name = "product")
@AttributeOverride(name = "id", column = @Column(name = "id"))
@Getter
@Setter
@FieldNameConstants(asEnum = true)
public class Product extends PanacheEntity {
    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "description", length = 1000)
    private String description;

    @Column(name = "price", nullable = false)
    private long price;

    @Column(name = "currency", length = 3, nullable = false)
    private String currency = "PLN";

    @Embedded private ProductCategory category;

    @Column(name = "last_modified", nullable = false)
    private Instant lastModified;

    @PrePersist
    @PreUpdate
    void modified() {
        lastModified = Instant.now();
    }
}
