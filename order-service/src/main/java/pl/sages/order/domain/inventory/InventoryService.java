package pl.sages.order.domain.inventory;

import jakarta.enterprise.context.ApplicationScoped;
import org.jmolecules.ddd.annotation.Service;

@Service
@ApplicationScoped
public class InventoryService {
    public void updateInventory(Long productId, long quantity) {
        if (productId == null || productId <= 0 || quantity <= 0) {
            throw new IllegalArgumentException();
        }
    }
}
