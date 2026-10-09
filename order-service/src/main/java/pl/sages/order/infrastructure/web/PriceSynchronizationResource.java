package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.order.OrderCommandHandler;
import pl.sages.order.domain.order.PriceSynchronizationService;
import pl.sages.order.domain.order.command.SyncPricesCommand;

@Path("/orders/sync/prices")
@Produces(MediaType.APPLICATION_JSON)
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PriceSynchronizationResource {
    private final OrderCommandHandler commands;

    @PUT
    public PriceSynchronizationService.Result sync() {
        return commands.handle(new SyncPricesCommand());
    }
}
