package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import pl.sages.order.domain.order.Discount;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.domain.order.OrderItem;
import pl.sages.order.domain.order.OrderService;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;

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
public class OrderResource {

    private final OrderService orderService;

    @GET
    @Path("/{orderId}")
    @Operation(summary = "Read order and its items")
    @APIResponse(
            responseCode = "200",
            description = "Order",
            content =
                    @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = FullOrderView.class)))
    public FullOrderView getOrder(@PathParam("orderId") Long orderId) {
        var full =
                orderService
                        .fetchFullOrder(new OrderId(orderId))
                        .orElseThrow(NotFoundException::new);
        return toView(full);
    }

    public static FullOrderView toView(OrderService.FullOrder full) {
        var order = full.order();
        return new FullOrderView(
                new OrderView(
                        order.getId().id(),
                        order.getOrderDate(),
                        order.getCustomerId(),
                        order.getDiscount().jsonValue(),
                        Long.toString(order.getSubtotalPrice()),
                        Long.toString(order.getTotalPrice()),
                        order.isPlaced()),
                full.items().stream().map(OrderResource::itemView).toList());
    }

    @GET
    @Path("/customer/{customerId}")
    public List<FullOrderView> getCustomerOrders(@PathParam("customerId") Long customerId) {
        return orderService.fetchOrderByCustomerId(customerId).stream()
                .map(OrderResource::toView)
                .toList();
    }

    @POST
    @Operation(summary = "Create empty order")
    public Long createNewOrder(CreateOrderDTO createOrderDTO) {
        if (createOrderDTO == null) {
            throw new BadRequestException("Order is required");
        }
        return orderService.createOrder(createOrderDTO.customerId()).id();
    }

    @POST
    @Path("/{orderId}/items")
    @Operation(summary = "Add or replace a product quantity")
    public boolean addItemToOrder(@PathParam("orderId") Long orderId, ItemDTO itemDTO) {
        if (itemDTO == null) {
            throw new BadRequestException("Item is required");
        }
        if (!orderService.addItem(
                new OrderId(orderId), itemDTO.productId(), itemDTO.quantity(), itemDTO.price())) {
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
        if (!orderService.applyDiscount(
                new OrderId(orderId), Discount.of(dto.discountPercentage()))) {
            throw new NotFoundException();
        }
        return true;
    }

    @POST
    @Path("/{orderId}/place")
    @Operation(summary = "Place an order atomically with its outbox event")
    public boolean placeOrder(@PathParam("orderId") Long orderId) {
        if (!orderService.placeOrder(new OrderId(orderId))) {
            throw new NotFoundException();
        }
        return true;
    }

    @DELETE
    @Path("/{orderId}/items/{productId}")
    @Operation(summary = "Remove product from order")
    public boolean removeItemFromOrder(
            @PathParam("orderId") Long orderId, @PathParam("productId") Long productId) {
        return orderService
                .removeItem(new OrderId(orderId), productId)
                .orElseThrow(NotFoundException::new);
    }

    private static OrderItemView itemView(OrderItem item) {
        return new OrderItemView(
                item.getId(),
                item.getProductId(),
                item.getQuantity(),
                new PriceView(Long.toString(item.getPrice().value()), item.getPrice().currency()),
                Long.toString(item.getTotalPrice()));
    }

    public record FullOrderView(OrderView order, List<OrderItemView> items) {}

    public record OrderView(
            Long id,
            LocalDate orderDate,
            Long customerId,
            String discount,
            String subtotalPrice,
            String totalPrice,
            boolean placed) {}

    public record OrderItemView(
            Long id, Long productId, Quantity quantity, PriceView price, String totalPrice) {}

    public record PriceView(String value, String currency) {}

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
