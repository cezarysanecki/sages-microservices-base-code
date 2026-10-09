package pl.sages.order.infrastructure.web;

import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import lombok.RequiredArgsConstructor;
import pl.sages.order.infrastructure.saga.SimpleSaga;
import pl.sages.order.infrastructure.saga.SimpleSagaStore;

@Path("/orders/{orderId}/simple-process")
@Produces(MediaType.APPLICATION_JSON)
@RunOnVirtualThread
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class SimpleSagaResource {
    private final SimpleSaga saga;
    private final SimpleSagaStore store;

    @POST
    public SimpleSagaStore.Status start(@PathParam("orderId") long orderId) throws Exception {
        return saga.start(orderId);
    }

    @GET
    public SimpleSagaStore.Status status(@PathParam("orderId") long orderId) {
        return store.status(orderId);
    }
}
