package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import pl.sages.order.infrastructure.auth.SecurityAccess;

@Path("/auth/me")
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class IdentityResource {
    private final SecurityAccess access;

    @GET
    public Map<String, Object> me() {
        return Map.of("subject", access.subject(), "customerId", access.customer());
    }
}
