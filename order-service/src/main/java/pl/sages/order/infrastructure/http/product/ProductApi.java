package pl.sages.order.infrastructure.http.product;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

@Path("/v1/products")
@RegisterRestClient(configKey = "product-api")
public interface ProductApi {
    @GET
    @Path("/{id}")
    ProductDto get(@PathParam("id") long id);

    @GET
    @Path("/{id}")
    Response getWithMetadata(@PathParam("id") long id);

    record ProductDto(long id, String name, String price, String currency) {}
}
