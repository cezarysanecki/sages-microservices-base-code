package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import lombok.RequiredArgsConstructor;
import pl.sages.order.infrastructure.auth.SecurityAccess;
import pl.sages.order.infrastructure.config.CustomerPolicy;

@Path("/configuration/customer-policy")
@Produces(MediaType.APPLICATION_JSON)
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class CustomerPolicyResource {
    private final CustomerPolicy policy;
    private final SecurityAccess access;

    @GET
    public CustomerPolicy.View get() {
        access.role("ADMIN");
        return policy.view();
    }
}
