package pl.sages.order.domain.fixture;

import org.jmolecules.ddd.annotation.AggregateRoot;
import pl.sages.order.infrastructure.web.OrderCommandResource;

@AggregateRoot
public class WrongAggregate {
    private OrderCommandResource adapter;
}
