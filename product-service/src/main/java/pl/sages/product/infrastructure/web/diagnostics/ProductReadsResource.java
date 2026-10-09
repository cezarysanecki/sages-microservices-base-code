package pl.sages.product.infrastructure.web.diagnostics;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import java.util.Map;
import lombok.RequiredArgsConstructor;

@Path("/diagnostics/products")
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class ProductReadsResource {
    private final ProductReads reads;

    @GET
    public Map<String, Long> get() {
        return Map.of("reads", reads.total());
    }
}
