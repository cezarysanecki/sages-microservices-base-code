package pl.sages.order.infrastructure.query.order;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.infrastructure.persistence.PanacheOrderRepository;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class ProjectionStore {
    private final EntityManager em;
    private final PanacheOrderRepository orders;
    private final ObjectMapper json;

    @Transactional
    public int drain() {
        @SuppressWarnings("unchecked")
        List<ProjectionJob> jobs =
                em.createNativeQuery(
                                "SELECT * FROM order_projection_job ORDER BY order_id LIMIT 100 FOR"
                                        + " UPDATE SKIP LOCKED",
                                ProjectionJob.class)
                        .getResultList();
        for (var job : jobs) {
            var order = orders.findOne(new OrderId(job.orderId));
            if (order.isPresent()) {
                OrderProjection view = em.find(OrderProjection.class, job.orderId);
                boolean fresh = view == null;
                if (fresh) {
                    view = new OrderProjection();
                    view.orderId = job.orderId;
                }
                view.customerId = order.get().getCustomerId();
                view.generation = job.generation;
                view.updatedAt = Instant.now();
                try {
                    view.payload = json.writeValueAsString(OrderViews.from(order.get()));
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
                if (fresh) {
                    em.persist(view);
                }
            }
            em.remove(job);
        }
        return jobs.size();
    }

    @Transactional
    public JsonNode get(long id) {
        var row = em.find(OrderProjection.class, id);
        if (row == null) {
            throw new NotFoundException("Projection not available yet");
        }
        try {
            return json.readTree(row.payload);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    @Transactional
    public void rebuild() {
        em.createQuery("delete from OrderProjection").executeUpdate();
        em.createNativeQuery(
                        "INSERT INTO order_projection_job(order_id,generation) SELECT id,1 FROM"
                                + " orders ON CONFLICT(order_id) DO UPDATE SET"
                                + " generation=order_projection_job.generation+1")
                .executeUpdate();
    }
}
