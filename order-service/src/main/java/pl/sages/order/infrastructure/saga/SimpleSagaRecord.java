package pl.sages.order.infrastructure.saga;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "simple_order_saga")
public class SimpleSagaRecord extends PanacheEntityBase {
    @Id public UUID id;

    @Column(nullable = false, unique = true)
    public long orderId;

    @Column(nullable = false)
    public String state;

    @Column(nullable = false, columnDefinition = "text")
    public String commandJson;

    public String failureCode;

    @Column(nullable = false)
    public Instant updatedAt;
}
