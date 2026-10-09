package pl.sages.product.infrastructure.web;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.ext.Provider;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@Provider
public class InstanceHeaderFilter implements ContainerResponseFilter {
    private final String instance;

    public InstanceHeaderFilter(@ConfigProperty(name = "product.instance-id") String instance) {
        this.instance = instance;
    }

    @Override
    public void filter(ContainerRequestContext request, ContainerResponseContext response) {
        response.getHeaders().putSingle("X-Product-Instance", instance);
    }
}
