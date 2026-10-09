package pl.sages.order.infrastructure.auth;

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
    private final OrderOwnership ownership;

    public AuthorizationFilter(SecurityAccess access, OrderOwnership ownership) {
        this.access = access;
        this.ownership = ownership;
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
        if (path.startsWith("catalog/")) {
            return;
        }
        if (path.startsWith("payments")
                || path.equals("orders/sync/prices")
                || path.equals("order-views/rebuild")
                || path.startsWith("distributed-cache/")) {
            access.role("ADMIN");
            return;
        }
        access.role("USER");
        if (path.startsWith("orders/customer/")) {
            access.ownsCustomer(id(path.substring("orders/customer/".length())));
        } else if (path.startsWith("oidc-lab/customers/")) {
            access.ownsCustomer(id(path.substring("oidc-lab/customers/".length())));
        } else if (path.matches("(?:orders|order-views)/[0-9]+(?:/.*)?")) {
            ownership.check(id(path.split("/")[1]));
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
