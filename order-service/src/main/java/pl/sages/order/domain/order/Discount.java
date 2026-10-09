package pl.sages.order.domain.order;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;
import java.math.RoundingMode;

@Embeddable
@org.jmolecules.ddd.annotation.ValueObject
public record Discount(
        @Column(name = "discount", precision = 5, scale = 2, nullable = false)
                BigDecimal percentage)
        implements Comparable<Discount> {
    public static final Discount NONE = new Discount(BigDecimal.ZERO);

    public Discount {
        if (percentage == null
                || percentage.signum() < 0
                || percentage.compareTo(new BigDecimal("100")) > 0) {
            throw new IllegalArgumentException("Discount must be between 0 and 100");
        }
        try {
            percentage = percentage.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("At most two decimal places required", e);
        }
    }

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static Discount of(BigDecimal percentage) {
        return new Discount(percentage);
    }

    public static Discount of(String percentage) {
        if (percentage == null) {
            throw new IllegalArgumentException("Discount required");
        }
        return of(new BigDecimal(percentage));
    }

    @JsonValue
    public String jsonValue() {
        return percentage.toPlainString();
    }

    public long applyTo(long subtotal) {
        if (subtotal < 0) {
            throw new IllegalArgumentException("Non-negative subtotal required");
        }
        return BigDecimal.valueOf(subtotal)
                .multiply(new BigDecimal("100").subtract(percentage))
                .divide(new BigDecimal("100"), 0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    @Override
    public int compareTo(Discount other) {
        return percentage.compareTo(other.percentage);
    }
}
