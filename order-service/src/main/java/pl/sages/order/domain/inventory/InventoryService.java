package pl.sages.order.domain.inventory;

import jakarta.enterprise.context.ApplicationScoped;
import pl.sages.order.domain.order.Quantity;

@ApplicationScoped
public class InventoryService {

    public void updateInventory(Long productId, Quantity quantity) {
        // procesowanie...
    }
}
