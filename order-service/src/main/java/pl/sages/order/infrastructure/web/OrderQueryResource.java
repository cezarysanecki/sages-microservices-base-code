package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import pl.sages.order.infrastructure.query.order.GetCustomerOrdersQuery;
import pl.sages.order.infrastructure.query.order.GetOrderQuery;
import pl.sages.order.infrastructure.query.order.OrderQueryService;
import pl.sages.order.infrastructure.query.order.OrderViews.FullOrderView;

@Path("/orders")
@Produces(MediaType.APPLICATION_JSON)
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class OrderQueryResource {
    private final OrderQueryService queries;

    @GET
    @Path("/{orderId}")
    @APIResponse(
            responseCode = "200",
            description = "Order",
            content =
                    @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = FullOrderView.class)))
    @APIResponse(
            responseCode = "404",
            description = "Order not found",
            content =
                    @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = DomainValidationMapper.Error.class)))
    public FullOrderView get(@PathParam("orderId") long id) {
        return queries.handle(new GetOrderQuery(id));
    }

    @GET
    @Path("/customer/{customerId}")
    public List<FullOrderView> customer(@PathParam("customerId") long id) {
        return queries.handle(new GetCustomerOrdersQuery(id));
    }
}
