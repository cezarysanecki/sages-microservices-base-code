package pl.sages.order.infrastructure.distributedcache;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import org.eclipse.microprofile.rest.client.annotation.RegisterClientHeaders;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;
import pl.sages.order.infrastructure.logging.CorrelationHeaders;

@RegisterClientHeaders(CorrelationHeaders.class)
@Path("/products")
@RegisterRestClient(configKey = "product-price-api")
public interface ProductPriceClient {
    @GET
    @Path("/{id}/price")
    MoneySnapshot get(@PathParam("id") long id);
}
