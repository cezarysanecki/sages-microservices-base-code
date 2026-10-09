package pl.sages.product.infrastructure.web.v2;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import pl.sages.product.application.FindProduct;

@Path("/v2/products")
@Produces(MediaType.APPLICATION_JSON)
public class V2ProductResource {
    private final FindProduct findProduct;
    private final V2ProductMapper mapper;

    @Inject
    public V2ProductResource(FindProduct findProduct, V2ProductMapper mapper) {
        this.findProduct = findProduct;
        this.mapper = mapper;
    }

    @GET
    @Path("/{id}")
    public V2ProductMapper.ProductDto find(@PathParam("id") long id) {
        return mapper.toDto(findProduct.byId(id).orElseThrow(NotFoundException::new));
    }
}
