package pl.sages.order.domain.order;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

@org.jmolecules.ddd.annotation.Repository
public interface OrderRepository {

    void upsert(Order order);

    Optional<Order> findOne(OrderId id);

    Optional<Order> findOneForUpdate(OrderId id);

    Stream<Order> findMany();

    boolean deleteById(OrderId id);

    List<Order> findByCustomerId(Long customerId);

    List<Order> findOrdersWithinDateRange(LocalDate startDate, LocalDate endDate);
}
