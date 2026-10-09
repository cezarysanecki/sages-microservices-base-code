package pl.sages.order.domain.order;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter(AccessLevel.PACKAGE)
@Entity
@Table(name = "order_items")
public class OrderItem {
    @Id
    @GeneratedValue
    @Column(name = "id")
    private Long id;

    @Column(name = "product_id", nullable = false)
    private Long productId; // związek z innym agregatem o nazwie Product

    @Embedded private Quantity quantity;
    @Embedded private Price price;

    OrderItem(Long productId, Quantity quantity, Price price) { // konstruktor o zakresie pakietowym
        this.productId = productId;
        this.quantity = quantity;
        this.price = price;
    }

    // required only for hibernate
    protected OrderItem() {}

    @JsonFormat(shape = JsonFormat.Shape.STRING)
    public long getTotalPrice() {
        return price.multiply(quantity).value();
    }
}
