package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.order.PriceSynchronizationService;

@Path("/orders/sync/prices")
@Produces(MediaType.APPLICATION_JSON)
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PriceSynchronizationResource {
    private final PriceSynchronizationService synchronization;

    @PUT
    public PriceSynchronizationService.Result sync() {
        return synchronization.sync();
    }
}
