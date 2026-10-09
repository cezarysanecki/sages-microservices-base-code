package pl.sages.order.infrastructure.web;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import lombok.RequiredArgsConstructor;
import pl.sages.order.infrastructure.query.order.ProjectionStore;

@Path("/order-views")
@Produces(MediaType.APPLICATION_JSON)
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class OrderProjectionResource {
    private final ProjectionStore store;

    @GET
    @Path("/{id}")
    public JsonNode get(@PathParam("id") long id) {
        return store.get(id);
    }

    @POST
    @Path("/rebuild")
    public Response rebuild() {
        store.rebuild();
        return Response.accepted().build();
    }
}
