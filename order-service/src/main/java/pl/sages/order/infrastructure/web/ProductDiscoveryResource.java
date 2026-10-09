package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import pl.sages.order.infrastructure.http.product.ProductApi;

@Path("/catalog/products")
public class ProductDiscoveryResource {
    private final ProductApi api;

    @Inject
    public ProductDiscoveryResource(@RestClient ProductApi api) {
        this.api = api;
    }

    @GET
    @Path("/{id}")
    public Response lookup(@PathParam("id") long id) {
        try (Response upstream = api.getWithMetadata(id)) {
            return Response.status(upstream.getStatus())
                    .type(upstream.getMediaType())
                    .entity(upstream.readEntity(byte[].class))
                    .header("X-Product-Instance", upstream.getHeaderString("X-Product-Instance"))
                    .build();
        }
    }
}
