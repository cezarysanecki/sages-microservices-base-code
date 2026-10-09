package pl.sages.payment.infrastructure.bank;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.UUID;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

@Path("/authorizations")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@RegisterRestClient(configKey = "bank-api")
public interface BankApi {
    @POST
    Authorization authorize(
            @HeaderParam("Idempotency-Key") String commandId, BankAuthorizationRequest request);

    record Authorization(UUID authorizationId) {}
}
