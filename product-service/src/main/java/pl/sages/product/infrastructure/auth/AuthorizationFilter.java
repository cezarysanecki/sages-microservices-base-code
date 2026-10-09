package pl.sages.product.infrastructure.auth;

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
        if (method.equals("GET")
                && (path.startsWith("products")
                        || path.startsWith("v1/products")
                        || path.startsWith("v2/products"))) {
            return;
        }
        access.role((path.equals("auth/me") || path.startsWith("limits/")) ? "USER" : "ADMIN");
    }

    private static long id(String text) {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException invalid) {
            throw new BadRequestException("Invalid identifier");
        }
    }
}
