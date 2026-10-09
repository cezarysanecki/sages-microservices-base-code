package pl.sages.product.infrastructure.web;

import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import lombok.RequiredArgsConstructor;
import pl.sages.product.infrastructure.distributedcache.MoneySnapshot;
import pl.sages.product.infrastructure.distributedcache.ProductPrices;

@Path("/products")
@RunOnVirtualThread
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class DistributedPriceResource {
    private final ProductPrices prices;

    @GET
    @Path("/{id}/price")
    public MoneySnapshot get(@PathParam("id") long id) {
        return prices.get(id);
    }
}
