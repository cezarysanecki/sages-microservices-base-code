package pl.sages.apigateway.infrastructure.auth;

import jakarta.annotation.Priority;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.ext.Provider;

@Provider
@Priority(Priorities.AUTHORIZATION)
public class AuthorizationFilter implements ContainerRequestFilter {
    private final SecurityAccess access;

    public AuthorizationFilter(SecurityAccess access) {
        this.access = access;
    }

    @Override
    public void filter(ContainerRequestContext request) {
        if (!access.enabled()) {
            return;
        }
        String path = request.getUriInfo().getPath().replaceFirst("^/", "");
        String method = request.getMethod();
        if (path.startsWith("q/")) {
            return;
        }
        access.role(path.startsWith("reports") || path.startsWith("cache/") ? "ADMIN" : "USER");
        if (path.startsWith("order-details/")) {
            access.ownsCustomer(id(path.substring("order-details/".length())));
        }
    }

    private static long id(String text) {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException invalid) {
            throw new BadRequestException("Invalid identifier");
        }
    }
}
