package pl.sages.order.domain.eventorder;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.time.LocalDate;
import pl.sages.order.domain.order.Discount;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = OrderEvent.Created.class, name = "created"),
    @JsonSubTypes.Type(value = OrderEvent.ItemAdded.class, name = "item_added"),
    @JsonSubTypes.Type(value = OrderEvent.DiscountApplied.class, name = "discount_applied"),
    @JsonSubTypes.Type(value = OrderEvent.Placed.class, name = "placed")
})
public sealed interface OrderEvent {
    record Created(long customerId, LocalDate date) implements OrderEvent {}

    record ItemAdded(long productId, Quantity quantity, Price price) implements OrderEvent {}

    record DiscountApplied(Discount discount) implements OrderEvent {}

    record Placed() implements OrderEvent {}
}
