package pl.sages.order.infrastructure.concurrency;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.order.Order;
import pl.sages.order.domain.order.OrderChangeRecorder;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.domain.order.OrderRepository;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class DiscountTransactions {
    private final OrderRepository orders;
    private final OrderChangeRecorder changes;
    private final EntityManager em;

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public Result optimistic(long id, BigDecimal points, Long expectedVersion) {
        Order order = orders.findOne(new OrderId(id)).orElseThrow(NotFoundException::new);
        if (expectedVersion != null && expectedVersion != order.getVersion()) {
            throw new OptimisticLockException("Stale order version");
        }
        order.increaseDiscountBy(points);
        changes.changed(order.getId());
        em.flush();
        return new Result(order.getDiscount().jsonValue(), order.getVersion());
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public Result pessimistic(long id, BigDecimal points, int timeoutMillis) {
        if (timeoutMillis < 1 || timeoutMillis > 2000) {
            throw new IllegalArgumentException("Lock timeout must be 1..2000 ms");
        }
        // Hibernate/PostgreSQL does not honor every positive JPA lock.timeout hint.
        em.createNativeQuery("SET LOCAL lock_timeout = '" + timeoutMillis + "ms'").executeUpdate();
        Order order = orders.findOneForUpdate(new OrderId(id)).orElseThrow(NotFoundException::new);
        order.increaseDiscountBy(points);
        changes.changed(order.getId());
        em.flush();
        return new Result(order.getDiscount().jsonValue(), order.getVersion());
    }

    public record Result(String discount, long version) {}
}
