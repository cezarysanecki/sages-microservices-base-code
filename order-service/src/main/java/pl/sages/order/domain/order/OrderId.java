package pl.sages.order.domain.order;

import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import org.jmolecules.ddd.types.Identifier;

@Embeddable
@org.jmolecules.ddd.annotation.ValueObject
public record OrderId(@JsonValue @Column(name = "id") Long id) implements Identifier {
    public OrderId {
        if (id == null || id <= 0) {
            throw new IllegalArgumentException("Positive order id required");
        }
    }
}
