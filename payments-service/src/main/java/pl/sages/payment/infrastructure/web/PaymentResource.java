package pl.sages.payment.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import pl.sages.payment.domain.payment.PaymentService;

@Path("/payments")
@Produces(MediaType.APPLICATION_JSON)
public class PaymentResource {
    private final PaymentService payments;

    @Inject
    public PaymentResource(PaymentService payments) {
        this.payments = payments;
    }

    @GET
    @Path("/order/{orderId}")
    public PaymentView find(@PathParam("orderId") long orderId) {
        var p = payments.find(orderId).orElseThrow(NotFoundException::new);
        return new PaymentView(
                p.getId(),
                p.getOrderId(),
                Long.toString(p.getAmount()),
                p.getCurrency(),
                p.getStatus().name());
    }

    public record PaymentView(
            Long id, long orderId, String amount, String currency, String status) {}
}
