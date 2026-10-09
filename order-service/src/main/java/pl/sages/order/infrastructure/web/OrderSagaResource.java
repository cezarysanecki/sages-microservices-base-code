package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import pl.sages.order.infrastructure.saga.SagaStore;

@Path("/orders")
@Produces(MediaType.APPLICATION_JSON)
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class OrderSagaResource {
    private final SagaStore store;

    @POST
    @Path("/{orderId}/process")
    public Response start(@PathParam("orderId") long orderId, @Context UriInfo uri) {
        UUID id = store.start(orderId);
        return Response.accepted(Map.of("sagaId", id))
                .location(uri.getBaseUriBuilder().path("order-processes/{id}").build(id))
                .build();
    }
}
