package pl.sages.order.infrastructure.query.order;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.infrastructure.persistence.PanacheOrderRepository;
import pl.sages.order.infrastructure.query.order.OrderViews.FullOrderView;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class OrderQueryService {
    private final PanacheOrderRepository orders;

    @Transactional
    public FullOrderView handle(GetOrderQuery query) {
        return orders.findOne(new OrderId(query.orderId()))
                .map(OrderViews::from)
                .orElseThrow(NotFoundException::new);
    }

    @Transactional
    public List<FullOrderView> handle(GetCustomerOrdersQuery query) {
        if (query.customerId() <= 0) {
            throw new IllegalArgumentException("Customer id must be positive");
        }
        return orders.findByCustomerId(query.customerId()).stream().map(OrderViews::from).toList();
    }
}
