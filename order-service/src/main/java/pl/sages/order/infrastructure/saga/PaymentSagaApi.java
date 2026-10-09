package pl.sages.order.infrastructure.saga;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.UUID;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

@Path("/saga")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@RegisterRestClient(configKey = "saga-payment")
public interface PaymentSagaApi {
    @POST
    @Path("/commands")
    Response command(@HeaderParam("Authorization") String bearer, SagaProtocol.Command command);

    @GET
    @Path("/results/{id}")
    Response result(@HeaderParam("Authorization") String bearer, @PathParam("id") UUID id);

    @POST
    @Path("/results/{id}/ack")
    Response acknowledge(@HeaderParam("Authorization") String bearer, @PathParam("id") UUID id);
}
