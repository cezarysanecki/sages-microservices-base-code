package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import pl.sages.order.infrastructure.auth.SecurityAccess;
import pl.sages.order.infrastructure.saga.SagaStore;

@Path("/order-processes")
@Produces(MediaType.APPLICATION_JSON)
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class OrderProcessResource {
    private final SagaStore store;
    private final SecurityAccess access;

    @GET
    @Path("/{id}")
    public SagaStore.Status status(@PathParam("id") UUID id) {
        var status = store.status(id);
        access.ownsCustomer(status.customerId());
        return status;
    }
}
