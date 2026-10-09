package pl.sages.order.domain.order;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

@Embeddable
public record Quantity(@Column(name = "quantity") int value) {

    public Quantity {
        if (value <= 0) {
            throw new IllegalArgumentException("Positive quantity required");
        }
    }
}
