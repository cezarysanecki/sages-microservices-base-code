package pl.sages.order.domain.order;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public interface OrderRepository {

    void upsert(Order order);

    Optional<Order> findOne(Long id);

    Stream<Order> findMany();

    boolean deleteById(Long id);

    List<Order> findByCustomerId(Long customerId);

    List<Order> findOrdersWithinDateRange(LocalDate startDate, LocalDate endDate);
}
