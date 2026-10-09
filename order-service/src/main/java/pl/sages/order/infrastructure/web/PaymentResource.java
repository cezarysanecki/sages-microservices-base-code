package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import pl.sages.order.infrastructure.grpc.payment.GrpcPaymentClient;

@Path("/payments")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Payment RPC", description = "Finite gRPC stream demonstration")
public class PaymentResource {
    private final GrpcPaymentClient client;

    @Inject
    public PaymentResource(GrpcPaymentClient client) {
        this.client = client;
    }

    @POST
    public Response initiate(PaymentRequestDTO dto) {
        if (dto == null) {
            throw new BadRequestException("Payment request required");
        }
        long amount;
        try {
            amount = Long.parseLong(dto.amount());
        } catch (RuntimeException invalid) {
            throw new BadRequestException("Integer minor-unit amount required");
        }
        String currency = dto.currency() == null ? "PLN" : dto.currency();
        if (dto.orderId() <= 0
                || amount < 0
                || !("PLN".equals(currency) || "USD".equals(currency))) {
            throw new BadRequestException("Invalid payment");
        }
        var id = client.start(dto.orderId(), amount, currency);
        return Response.accepted(Map.of("requestId", id))
                .location(URI.create("/payments/requests/" + id))
                .build();
    }

    @GET
    @Path("/requests/{id}")
    public GrpcPaymentClient.ProgressView progress(@PathParam("id") UUID id) {
        var progress = client.progress(id);
        if (progress == null) {
            throw new NotFoundException();
        }
        return progress;
    }

    public record PaymentRequestDTO(long orderId, String amount, String currency) {}
}
