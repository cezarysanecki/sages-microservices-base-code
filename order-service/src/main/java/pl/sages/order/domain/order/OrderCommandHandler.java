package pl.sages.order.domain.order;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.order.command.AddOrderItemCommand;
import pl.sages.order.domain.order.command.ApplyDiscountCommand;
import pl.sages.order.domain.order.command.CreateOrderCommand;
import pl.sages.order.domain.order.command.PlaceOrderCommand;
import pl.sages.order.domain.order.command.RemoveOrderItemCommand;
import pl.sages.order.domain.order.command.SyncPricesCommand;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class OrderCommandHandler {
    private final OrderService orders;
    private final PriceSynchronizationService prices;

    public OrderId handle(CreateOrderCommand c) {
        return orders.createOrder(c.customerId());
    }

    public boolean handle(AddOrderItemCommand c) {
        return orders.addItem(c.orderId(), c.productId(), c.quantity(), c.price());
    }

    public boolean handle(ApplyDiscountCommand c) {
        return orders.applyDiscount(c.orderId(), c.discount());
    }

    public boolean handle(PlaceOrderCommand c) {
        return orders.placeOrder(c.orderId());
    }

    public Optional<Boolean> handle(RemoveOrderItemCommand c) {
        return orders.removeItem(c.orderId(), c.productId());
    }

    public PriceSynchronizationService.Result handle(SyncPricesCommand c) {
        return prices.sync();
    }
}
