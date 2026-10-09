package pl.sages.product.infrastructure.web;

import io.quarkus.panache.common.Page;
import io.quarkus.panache.common.Sort;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.UriBuilder;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import pl.sages.product.domain.product.Product;

@Path("/products")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Product", description = "Catalog projection and pagination")
public class ProductResource {
    private static final Set<String> ALLOWED =
            Set.of("id", "name", "description", "price", "currency", "category");
    private static final List<String> ALL =
            List.of("id", "name", "description", "price", "currency", "category");

    @GET
    @Transactional
    @Operation(
            summary = "Read page of products",
            description =
                    "page >= 0; size 1..100; fields: id,name,description,price,currency,category."
                            + " Repeat fields or separate them with commas.")
    public ProductPage getProducts(
            @QueryParam("page") @DefaultValue("0") int page,
            @QueryParam("size") @DefaultValue("10") int size,
            @QueryParam("fields") List<String> requested) {
        if (page < 0 || size < 1 || size > 100 || page > Integer.MAX_VALUE / size) {
            throw new BadRequestException(
                    "page >= 0, size 1..100 and offset within integer range required");
        }
        List<String> fields = fields(requested);
        var query = Product.<Product>findAll(Sort.by("id"));
        long total = query.count();
        long pages = (total + size - 1) / size;
        List<Map<String, Object>> items =
                query.page(Page.of(page, size)).list().stream()
                        .map(p -> project(p, fields))
                        .toList();
        boolean first = page == 0;
        boolean last = pages == 0 || page >= pages - 1;
        return new ProductPage(
                items,
                page,
                size,
                total,
                pages,
                first,
                last,
                last ? null : link(page + 1, size, fields),
                first
                        ? null
                        : link((int) Math.min(page - 1, Math.max(0, pages - 1)), size, fields));
    }

    @GET
    @Path("/{id}")
    @Transactional
    @Operation(summary = "Read one product")
    public Map<String, Object> getProduct(@PathParam("id") long id) {
        Product p = Product.findById(id);
        if (p == null) {
            throw new NotFoundException();
        }
        return project(p, ALL);
    }

    private static List<String> fields(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            return ALL;
        }
        var selected = new LinkedHashSet<String>();
        for (String field : requested) {
            for (String value : field.split(",", -1)) {
                value = value.trim();
                if (!ALLOWED.contains(value)) {
                    throw new BadRequestException("Unsupported projection field: " + value);
                }
                selected.add(value);
            }
        }
        return List.copyOf(selected);
    }

    private static Map<String, Object> project(Product p, List<String> fields) {
        var result = new LinkedHashMap<String, Object>();
        for (String field : fields) {
            result.put(
                    field,
                    switch (field) {
                        case "id" -> p.id;
                        case "name" -> p.getName();
                        case "description" -> p.getDescription();
                        case "price" -> Long.toString(p.getPrice());
                        case "currency" -> p.getCurrency();
                        case "category" -> p.getCategory();
                        default -> throw new IllegalArgumentException("Invalid projection");
                    });
        }
        return result;
    }

    private static String link(int page, int size, List<String> fields) {
        var uri =
                UriBuilder.fromPath("/products").queryParam("page", page).queryParam("size", size);
        fields.forEach(field -> uri.queryParam("fields", field));
        return uri.build().toString();
    }

    public record ProductPage(
            List<Map<String, Object>> items,
            int page,
            int size,
            long totalElements,
            long totalPages,
            boolean first,
            boolean last,
            String next,
            String previous) {}
}
