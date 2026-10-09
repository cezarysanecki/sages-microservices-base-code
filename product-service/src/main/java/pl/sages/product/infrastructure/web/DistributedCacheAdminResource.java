package pl.sages.product.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import pl.sages.product.infrastructure.distributedcache.HazelcastPrices;
import pl.sages.product.infrastructure.distributedcache.ProductPrices;

@Path("/distributed-cache")
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class DistributedCacheAdminResource {
    private final HazelcastPrices cache;
    private final ProductPrices prices;

    @GET
    @Path("/stats")
    public Map<String, Object> stats() {
        return prices.stats();
    }

    @POST
    @Path("/clear")
    public Response clear() {
        cache.clearForLab();
        return Response.noContent().build();
    }
}
