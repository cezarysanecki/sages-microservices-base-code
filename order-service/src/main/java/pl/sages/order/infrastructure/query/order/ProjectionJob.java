package pl.sages.order.infrastructure.query.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "order_projection_job")
public class ProjectionJob {
    @Id
    @Column(name = "order_id")
    public Long orderId;

    @Column(name = "generation", nullable = false)
    public long generation;
}
