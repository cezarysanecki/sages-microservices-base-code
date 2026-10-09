package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.order.Discount;
import pl.sages.order.domain.order.OrderId;
import pl.sages.order.domain.order.OrderService;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;

@Path("/orders")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class OrderResource {

    private final OrderService orderService;

    @GET
    @Path("/{orderId}")
    public OrderService.FullOrder getOrder(@PathParam("orderId") Long orderId) {
        return orderService
                .fetchFullOrder(new OrderId(orderId))
                .orElseThrow(NotFoundException::new);
    }

    @POST
    public Long createNewOrder(CreateOrderDTO createOrderDTO) {
        if (createOrderDTO == null) {
            throw new BadRequestException("Order is required");
        }
        return orderService.createOrder(createOrderDTO.customerId()).id();
    }

    @POST
    @Path("/{orderId}/items")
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
    public boolean placeOrder(@PathParam("orderId") Long orderId) {
        if (!orderService.placeOrder(new OrderId(orderId))) {
            throw new NotFoundException();
        }
        return true;
    }

    @DELETE
    @Path("/{orderId}/items/{productId}")
    public boolean removeItemFromOrder(
            @PathParam("orderId") Long orderId, @PathParam("productId") Long productId) {
        return orderService
                .removeItem(new OrderId(orderId), productId)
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

    public record ItemDTO(Long productId, Quantity quantity, Price price) {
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
