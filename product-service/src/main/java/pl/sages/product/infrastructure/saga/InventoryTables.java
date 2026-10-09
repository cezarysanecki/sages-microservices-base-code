package pl.sages.product.infrastructure.saga;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "inventory_stock")
class InventoryStock extends PanacheEntityBase {
    protected InventoryStock() {}

    @Id
    @Column(name = "product_id")
    long productId;

    @Column(name = "available", nullable = false)
    long available;
}

@Entity
@Table(name = "inventory_reservation")
class InventoryReservation extends PanacheEntityBase {
    protected InventoryReservation() {}

    @Id
    @Column(name = "saga_id")
    UUID sagaId;

    @Column(name = "lines_json", nullable = false, columnDefinition = "text")
    String linesJson;

    @Column(name = "released", nullable = false)
    boolean released;
}
