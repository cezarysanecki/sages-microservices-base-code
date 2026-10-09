package pl.sages.apigateway.composition;

import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;

@Path("/order-details")
@Produces(MediaType.APPLICATION_JSON)
@RunOnVirtualThread
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class OrderDetailsResource {
    private final CompositionService composition;

    @GET
    @Path("/{customerId}")
    public Response get(
            @PathParam("customerId") long customerId,
            @HeaderParam("Authorization") String authorization) {
        if (customerId <= 0) {
            return error(400, "Customer id must be positive");
        }
        try {
            return Response.ok(composition.compose(customerId, authorization)).build();
        } catch (IllegalArgumentException invalid) {
            return error(400, invalid.getMessage());
        } catch (TimeoutException timedOut) {
            return error(504, "Order service deadline exceeded");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return error(503, "Composition interrupted");
        } catch (Exception unavailable) {
            return error(503, "Order service unavailable");
        }
    }

    private static Response error(int status, String title) {
        return Response.status(status).entity(Map.of("status", status, "title", title)).build();
    }
}
