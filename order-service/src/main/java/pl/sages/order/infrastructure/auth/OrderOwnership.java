package pl.sages.order.infrastructure.auth;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.domain.order.OrderRepository;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class OrderOwnership {
    private final OrderRepository orders;
    private final SecurityAccess access;

    @Transactional
    public void check(long id) {
        if (!access.enabled()) {
            return;
        }
        var order = orders.findOne(new OrderId(id)).orElseThrow(NotFoundException::new);
        access.ownsCustomer(order.getCustomerId());
    }
}
