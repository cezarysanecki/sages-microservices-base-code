package pl.sages.order.infrastructure.web;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import pl.sages.order.infrastructure.concurrency.DiscountRetryCoordinator;
import pl.sages.order.infrastructure.concurrency.DiscountTransactions;

@Path("/orders/{id}/discount-increments")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class DiscountConcurrencyResource {
    private final DiscountTransactions transactions;
    private final DiscountRetryCoordinator retry;

    @POST
    public Response increment(@PathParam("id") long id, Command command) {
        if (command == null || command.mode() == null) {
            throw new IllegalArgumentException("Increment command required");
        }
        try {
            var result =
                    switch (command.mode()) {
                        case "OPTIMISTIC" ->
                                transactions.optimistic(
                                        id, command.percentagePoints(), command.expectedVersion());
                        case "RETRY" -> retry.increment(id, command.percentagePoints());
                        case "PESSIMISTIC" ->
                                transactions.pessimistic(
                                        id,
                                        command.percentagePoints(),
                                        command.lockTimeoutMillis() == null
                                                ? 200
                                                : command.lockTimeoutMillis());
                        default -> throw new IllegalArgumentException("Unknown concurrency mode");
                    };
            return Response.ok(result).build();
        } catch (RuntimeException failure) {
            if (DiscountRetryCoordinator.optimisticConflict(failure) || lockTimeout(failure)) {
                return Response.status(409)
                        .entity(
                                Map.of(
                                        "message",
                                        "Concurrent order update; retry with a fresh version"))
                        .build();
            }
            throw failure;
        }
    }

    private static boolean lockTimeout(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && "55P03".equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    public record Command(
            BigDecimal percentagePoints,
            String mode,
            Long expectedVersion,
            Integer lockTimeoutMillis) {}
}
