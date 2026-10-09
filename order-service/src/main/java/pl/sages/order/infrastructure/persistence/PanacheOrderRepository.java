package pl.sages.order.infrastructure.persistence;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import pl.sages.order.domain.order.Order;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.domain.order.OrderRepository;

@ApplicationScoped
public class PanacheOrderRepository
        implements OrderRepository, PanacheRepositoryBase<Order, OrderId> {

    @Override
    public void upsert(Order order) {
        if (order.getId() == null) {
            long next =
                    ((Number)
                                    getEntityManager()
                                            .createNativeQuery(
                                                    "select nextval('order_identifiers')")
                                            .getSingleResult())
                            .longValue();
            order.assignIdentity(new OrderId(next));
            persist(order);
        } else {
            getEntityManager().merge(order);
        }
    }

    @Override
    public Optional<Order> findOne(OrderId id) {
        return findByIdOptional(id);
    }

    @Override
    public Optional<Order> findOneForUpdate(OrderId id) {
        return Optional.ofNullable(findById(id, LockModeType.PESSIMISTIC_WRITE));
    }

    @Override
    public Stream<Order> findMany() {
        return streamAll();
    }

    @Override
    public boolean deleteById(OrderId id) {
        var order = findOne(id);
        order.ifPresent(this::delete);
        return order.isPresent();
    }

    @Override
    public List<Order> findByCustomerId(Long customerId) {
        return find("customerId", customerId).list();
    }

    @Override
    public List<Order> findOrdersWithinDateRange(LocalDate startDate, LocalDate endDate) {
        return find("orderDate between ?1 and ?2", startDate, endDate).list();
    }
}
