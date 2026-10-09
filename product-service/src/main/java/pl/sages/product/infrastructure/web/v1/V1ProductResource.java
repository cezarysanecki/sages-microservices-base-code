package pl.sages.product.infrastructure.web.v1;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import pl.sages.product.application.FindProduct;

@DeprecatedApi
@Path("/v1/products")
@Produces(MediaType.APPLICATION_JSON)
public class V1ProductResource {
    private final FindProduct findProduct;
    private final V1ProductMapper mapper;

    @Inject
    public V1ProductResource(FindProduct findProduct, V1ProductMapper mapper) {
        this.findProduct = findProduct;
        this.mapper = mapper;
    }

    @GET
    @Path("/{id}")
    public V1ProductMapper.ProductDto find(@PathParam("id") long id) {
        return mapper.toDto(findProduct.byId(id).orElseThrow(NotFoundException::new));
    }
}
