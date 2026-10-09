package pl.sages.apigateway.composition;

import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Response;
import lombok.RequiredArgsConstructor;

@Path("/cache/products")
@RunOnVirtualThread
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class ProductCacheResource {
    private final ProductCache cache;

    @DELETE
    @Path("/{id}")
    public Response invalidate(@PathParam("id") long id) {
        cache.invalidate(id);
        return Response.noContent().build();
    }
}
