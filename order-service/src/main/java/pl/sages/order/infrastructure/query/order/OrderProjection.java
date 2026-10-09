package pl.sages.order.infrastructure.query.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "order_projection")
public class OrderProjection {
    @Id
    @Column(name = "order_id")
    public Long orderId;

    @Column(name = "customer_id", nullable = false)
    public Long customerId;

    @Column(name = "payload", nullable = false, columnDefinition = "text")
    public String payload;

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt;

    @Column(name = "generation", nullable = false)
    public long generation;
}
