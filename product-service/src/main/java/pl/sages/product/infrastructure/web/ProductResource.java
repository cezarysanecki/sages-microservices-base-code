package pl.sages.product.infrastructure.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.panache.common.Page;
import io.quarkus.panache.common.Sort;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.EntityTag;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Request;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriBuilder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import pl.sages.product.domain.product.Product;
import pl.sages.product.domain.product.ProductCategory;
import pl.sages.product.infrastructure.distributedcache.PriceInvalidation;

@Path("/products")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Product", description = "Catalog projection and pagination")
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class ProductResource {
    private final ObjectMapper mapper;
    private final PriceInvalidation invalidation;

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
    public Response getProduct(
            @PathParam("id") long id, @Context Request request, @Context HttpHeaders headers) {
        Product p = Product.findById(id);
        if (p == null) {
            throw new NotFoundException();
        }
        Map<String, Object> body = project(p, ALL);
        EntityTag tag = tag(body);
        Response.ResponseBuilder conditional = request.evaluatePreconditions(tag);
        // RESTEasy Reactive 3.40.1 compares weak validators with EntityTag.equals.
        // GET If-None-Match requires weak comparison (RFC 9110 section 13.1.2).
        if (conditional == null
                && weakMatch(headers.getRequestHeader(HttpHeaders.IF_NONE_MATCH), tag)) {
            conditional = Response.notModified();
        }
        CacheControl cache = new CacheControl();
        cache.setPrivate(true);
        cache.setMaxAge(3600);
        return (conditional == null ? Response.ok(body) : conditional)
                .tag(tag)
                .lastModified(Date.from(p.getLastModified()))
                .cacheControl(cache)
                .build();
    }

    @PUT
    @Path("/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Transactional
    @Operation(summary = "Replace product representation")
    public Response updateProduct(@PathParam("id") long id, UpdateProduct input) {
        Product p = Product.findById(id);
        if (p == null) {
            throw new NotFoundException();
        }
        if (input == null
                || input.name() == null
                || input.name().isBlank()
                || input.name().length() > 255
                || input.description() != null && input.description().length() > 1000
                || input.currency() == null
                || !Set.of("PLN", "USD").contains(input.currency())
                || input.category() == null
                || input.category().categoryName() == null
                || input.category().categoryGroup() == null) {
            throw new BadRequestException("Valid name, currency and category required");
        }
        final long price;
        try {
            price = Long.parseLong(input.price());
        } catch (RuntimeException error) {
            throw new BadRequestException("price must contain integer minor units");
        }
        if (price < 0) {
            throw new BadRequestException("price must be nonnegative");
        }
        p.setName(input.name());
        p.setDescription(input.description());
        p.setPrice(price);
        p.setCurrency(input.currency());
        p.setCategory(input.category());
        invalidation.afterCommit(id);
        return Response.noContent().build();
    }

    public record UpdateProduct(
            String name,
            String description,
            String price,
            String currency,
            ProductCategory category) {}

    private static boolean weakMatch(List<String> values, EntityTag current) {
        if (values == null) {
            return false;
        }
        for (String value : values) {
            if (value.trim().equals("*")) {
                return true;
            }
            var matcher = Pattern.compile("(?:W/)?\\\"([^\\\"]*)\\\"").matcher(value);
            while (matcher.find()) {
                if (current.getValue().equals(matcher.group(1))) {
                    return true;
                }
            }
        }
        return false;
    }

    private EntityTag tag(Map<String, Object> body) {
        try {
            byte[] representation = mapper.writeValueAsBytes(body);
            return new EntityTag(
                    HexFormat.of()
                            .formatHex(
                                    MessageDigest.getInstance("SHA-256").digest(representation)));
        } catch (JsonProcessingException | NoSuchAlgorithmException failure) {
            throw new IllegalStateException("Cannot calculate product representation tag", failure);
        }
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
