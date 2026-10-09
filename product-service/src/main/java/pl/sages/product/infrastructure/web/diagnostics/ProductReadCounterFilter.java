package pl.sages.product.infrastructure.web.diagnostics;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.ext.Provider;

@Provider
public class ProductReadCounterFilter implements ContainerRequestFilter {
    private final ProductReads reads;

    public ProductReadCounterFilter(ProductReads reads) {
        this.reads = reads;
    }

    public void filter(ContainerRequestContext request) {
        String path = request.getUriInfo().getRequestUri().getRawPath();
        if (request.getMethod().equals("GET")
                && (path.startsWith("/v1/products/")
                        || path.startsWith("/v2/products/")
                        || path.startsWith("/products/"))) {
            reads.record();
        }
    }
}
