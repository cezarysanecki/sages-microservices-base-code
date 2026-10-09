package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import pl.sages.order.infrastructure.auth.SecurityAccess;

@Path("/oidc-lab")
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class OidcLabResource {
    private final SecurityAccess access;

    @GET
    @Path("/me")
    public Map<String, Object> me() {
        return Map.of("subject", access.subject(), "customerId", access.customer());
    }

    @GET
    @Path("/customers/{id}")
    public Map<String, Object> own(@PathParam("id") long id) {
        access.ownsCustomer(id);
        return Map.of("customerId", id);
    }
}
