package pl.sages.order.domain.inventory;

import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
@org.jmolecules.ddd.annotation.Service
public class InventoryService {

    public void updateInventory(Long productId, long quantity) {
        // procesowanie...
    }
}
