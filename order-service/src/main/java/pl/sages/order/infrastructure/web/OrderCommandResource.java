package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import pl.sages.order.domain.order.Discount;
import pl.sages.order.domain.order.OrderCommandHandler;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;
import pl.sages.order.domain.order.command.AddOrderItemCommand;
import pl.sages.order.domain.order.command.ApplyDiscountCommand;
import pl.sages.order.domain.order.command.CreateOrderCommand;
import pl.sages.order.domain.order.command.PlaceOrderCommand;
import pl.sages.order.domain.order.command.RemoveOrderItemCommand;
import pl.sages.order.infrastructure.auth.SecurityAccess;
import pl.sages.order.infrastructure.config.CustomerPolicy;
import pl.sages.order.infrastructure.query.order.OrderViews.PriceView;

@Path("/orders")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RequiredArgsConstructor(onConstructor_ = @Inject)
@Tag(name = "Order", description = "Order aggregate commands and reads")
@APIResponse(
        responseCode = "400",
        description = "Invalid command",
        content =
                @Content(
                        mediaType = "application/json",
                        schema = @Schema(implementation = DomainValidationMapper.Error.class)))
@APIResponse(
        responseCode = "404",
        description = "Order not found",
        content =
                @Content(
                        mediaType = "application/json",
                        schema = @Schema(implementation = DomainValidationMapper.Error.class)))
public class OrderCommandResource {

    private final OrderCommandHandler commands;
    private final SecurityAccess access;
    private final CustomerPolicy policy;

    @POST
    @Operation(summary = "Create empty order")
    public Long createNewOrder(CreateOrderDTO createOrderDTO) {
        if (createOrderDTO == null) {
            throw new BadRequestException("Order is required");
        }
        long customer = access.createCustomer(createOrderDTO.customerId());
        policy.check(customer);
        return commands.handle(new CreateOrderCommand(customer)).id();
    }

    @POST
    @Path("/{orderId}/items")
    @Operation(summary = "Add or replace a product quantity")
    public boolean addItemToOrder(@PathParam("orderId") Long orderId, ItemDTO itemDTO) {
        if (itemDTO == null) {
            throw new BadRequestException("Item is required");
        }
        if (!commands.handle(
                new AddOrderItemCommand(
                        new OrderId(orderId),
                        itemDTO.productId(),
                        itemDTO.quantity(),
                        itemDTO.price()))) {
            throw new NotFoundException();
        }
        return true;
    }

    @POST
    @Path("/{orderId}/apply-discount")
    @Operation(summary = "Apply an exact percentage discount")
    public boolean applyDiscount(@PathParam("orderId") Long orderId, ApplyDiscountDTO dto) {
        if (dto == null) {
            throw new BadRequestException("Discount is required");
        }
        if (!commands.handle(
                new ApplyDiscountCommand(
                        new OrderId(orderId), Discount.of(dto.discountPercentage())))) {
            throw new NotFoundException();
        }
        return true;
    }

    @POST
    @Path("/{orderId}/place")
    @Operation(summary = "Place an order atomically with its outbox event")
    public boolean placeOrder(@PathParam("orderId") Long orderId) {
        if (!commands.handle(new PlaceOrderCommand(new OrderId(orderId)))) {
            throw new NotFoundException();
        }
        return true;
    }

    @DELETE
    @Path("/{orderId}/items/{productId}")
    @Operation(summary = "Remove product from order")
    public boolean removeItemFromOrder(
            @PathParam("orderId") Long orderId, @PathParam("productId") Long productId) {
        return commands.handle(new RemoveOrderItemCommand(new OrderId(orderId), productId))
                .orElseThrow(NotFoundException::new);
    }

    public record ApplyDiscountDTO(BigDecimal discountPercentage) {
        public ApplyDiscountDTO {
            try {
                Discount.of(discountPercentage);
            } catch (IllegalArgumentException e) {
                throw new BadRequestException(
                        "Discount must be 0–100 with at most two decimal places", e);
            }
        }
    }

    public record CreateOrderDTO(Long customerId) {
        public CreateOrderDTO {
            if (customerId == null || customerId <= 0) {
                throw new BadRequestException("Customer id must be positive");
            }
        }
    }

    public record ItemDTO(
            Long productId,
            Quantity quantity,
            @Schema(implementation = PriceView.class) Price price) {
        public ItemDTO {
            if (productId == null
                    || productId <= 0
                    || quantity == null
                    || price == null
                    || quantity.value() <= 0
                    || price.value() < 0) {
                throw new BadRequestException(
                        "Product, quantity and price must satisfy domain rules");
            }
        }
    }
}
