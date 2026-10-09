package pl.sages.product.infrastructure.limits;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.ext.Provider;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@Provider
public class LimitResponseFilter implements ContainerResponseFilter {
    private final String instance;

    public LimitResponseFilter(@ConfigProperty(name = "lab.instance") String instance) {
        this.instance = instance;
    }

    @Override
    public void filter(ContainerRequestContext request, ContainerResponseContext response) {
        if (request.getUriInfo().getPath().replaceFirst("^/", "").startsWith("limits/")) {
            response.getHeaders().putSingle("X-Instance", instance);
        }
    }
}
