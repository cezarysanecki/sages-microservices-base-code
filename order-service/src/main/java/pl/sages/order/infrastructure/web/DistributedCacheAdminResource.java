package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import pl.sages.order.infrastructure.distributedcache.CatalogPrices;
import pl.sages.order.infrastructure.distributedcache.HazelcastPrices;

@Path("/distributed-cache")
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class DistributedCacheAdminResource {
    private final HazelcastPrices cache;
    private final CatalogPrices prices;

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
