package pl.sages.order.infrastructure.query.order;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.order.OrderChangeRecorder;
import pl.sages.order.domain.order.OrderId;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class ProjectionRecorder implements OrderChangeRecorder {
    private final EntityManager em;

    @Transactional(Transactional.TxType.MANDATORY)
    public void changed(OrderId id) {
        em.createNativeQuery(
                        "INSERT INTO order_projection_job(order_id,generation) VALUES(?1,1) ON"
                                + " CONFLICT(order_id) DO UPDATE SET"
                                + " generation=order_projection_job.generation+1")
                .setParameter(1, id.id())
                .executeUpdate();
    }
}
