package pl.sages.order.domain.order;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.util.Objects;

@Embeddable
@org.jmolecules.ddd.annotation.ValueObject
public record Price(
        @JsonFormat(shape = JsonFormat.Shape.STRING) @Column(name = "price") long value,
        @Column(name = "currency", length = 3, nullable = false) String currency) {

    public Price {
        if (value < 0 || !("USD".equals(currency) || "PLN".equals(currency))) {
            throw new IllegalArgumentException("Non-negative price in USD or PLN required");
        }
    }

    public Price add(Price other) {
        Objects.requireNonNull(other, "price");
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException("Cannot add different currencies");
        }
        return new Price(Math.addExact(value, other.value), currency);
    }

    public Price multiply(Quantity quantity) {
        Objects.requireNonNull(quantity, "quantity");
        return new Price(Math.multiplyExact(value, quantity.value()), currency);
    }
}
