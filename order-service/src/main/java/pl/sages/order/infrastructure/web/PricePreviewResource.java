package pl.sages.order.infrastructure.web;

import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Response;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.order.OrderCommandHandler;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;
import pl.sages.order.domain.order.command.AddOrderItemCommand;
import pl.sages.order.infrastructure.distributedcache.CatalogPrices;
import pl.sages.order.infrastructure.distributedcache.MoneySnapshot;

@Path("/orders")
@RunOnVirtualThread
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PricePreviewResource {
    private final CatalogPrices prices;
    private final OrderCommandHandler commands;

    @GET
    @Path("/price-preview/{id}")
    public MoneySnapshot preview(@PathParam("id") long id) {
        return prices.get(id);
    }

    @POST
    @Path("/{id}/catalog-items")
    public Response add(@PathParam("id") long id, Item item) {
        if (item == null || item.quantity() == null || item.productId() <= 0) {
            throw new IllegalArgumentException("Product and quantity required");
        }
        var price =
                prices.get(
                        item.productId()); // external I/O is before the local command transaction
        if (!commands.handle(
                new AddOrderItemCommand(
                        new OrderId(id),
                        item.productId(),
                        item.quantity(),
                        new Price(Long.parseLong(price.value()), price.currency())))) {
            throw new NotFoundException();
        }
        return Response.accepted().build();
    }

    public record Item(long productId, Quantity quantity) {}
}
