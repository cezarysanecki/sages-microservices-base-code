package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.eventorder.EventOrder;
import pl.sages.order.domain.eventorder.OrderEvent;
import pl.sages.order.domain.eventorder.OrderEventStore;
import pl.sages.order.domain.order.Discount;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;
import pl.sages.order.infrastructure.auth.SecurityAccess;
import pl.sages.order.infrastructure.config.CustomerPolicy;

@Path("/v2/orders")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class EventOrderResource {
    private final OrderEventStore store;
    private final SecurityAccess access;
    private final CustomerPolicy policy;

    public record Create(long customerId) {}

    public record Item(long productId, Quantity quantity, Price price) {
        public Item {
            if (productId <= 0 || quantity == null || price == null) {
                throw new IllegalArgumentException("Valid item required");
            }
        }
    }

    public record View(EventOrder.State state, Price total) {}

    @POST
    public Response create(Create command) {
        if (command == null) {
            throw new BadRequestException("Body required");
        }
        long customer = access.createCustomer(command.customerId());
        policy.check(customer);
        var event = store.create(customer);
        return Response.created(URI.create("/v2/orders/" + event.orderId()))
                .entity(event)
                .tag("1")
                .build();
    }

    @GET
    @Path("/{id}")
    public Response get(@PathParam("id") long id) {
        var state = owned(id, false).state();
        return Response.ok(new View(state, state.total()))
                .tag(Long.toString(state.version()))
                .build();
    }

    @GET
    @Path("/{id}/replay")
    public OrderEventStore.Loaded replay(
            @PathParam("id") long id, @QueryParam("full") boolean full) {
        return owned(id, full);
    }

    @POST
    @Path("/{id}/items")
    public Response add(
            @PathParam("id") long id, @HeaderParam("If-Match") String version, Item command) {
        if (command == null) {
            throw new BadRequestException("Body required");
        }
        return append(
                id,
                version,
                new OrderEvent.ItemAdded(command.productId(), command.quantity(), command.price()));
    }

    @POST
    @Path("/{id}/discount")
    public Response discount(
            @PathParam("id") long id, @HeaderParam("If-Match") String version, Discount discount) {
        if (discount == null) {
            throw new BadRequestException("Discount required");
        }
        return append(id, version, new OrderEvent.DiscountApplied(discount));
    }

    @PUT
    @Path("/{id}/place")
    @Consumes(MediaType.WILDCARD)
    public Response place(@PathParam("id") long id, @HeaderParam("If-Match") String version) {
        return append(id, version, new OrderEvent.Placed());
    }

    @POST
    @Path("/{id}/snapshot")
    @Consumes(MediaType.WILDCARD)
    public Response snapshot(@PathParam("id") long id) {
        store.snapshot(owned(id, false).state());
        return Response.noContent().build();
    }

    private Response append(long id, String version, OrderEvent event) {
        owned(id, false);
        long expected = expected(version);
        var recorded = store.append(id, expected, event);
        return Response.ok(recorded).tag(Long.toString(recorded.version())).build();
    }

    private OrderEventStore.Loaded owned(long id, boolean full) {
        var loaded = store.load(id, full);
        access.ownsCustomer(loaded.state().customerId());
        return loaded;
    }

    private long expected(String value) {
        if (value == null) {
            throw new WebApplicationException("If-Match required", 428);
        }
        if (!value.matches("\"[1-9][0-9]*\"")) {
            throw new BadRequestException("One strong numeric ETag required");
        }
        try {
            return Long.parseLong(value.substring(1, value.length() - 1));
        } catch (NumberFormatException invalid) {
            throw new BadRequestException("Version out of range");
        }
    }
}
