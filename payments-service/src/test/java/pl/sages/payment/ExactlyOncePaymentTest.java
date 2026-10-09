package pl.sages.payment;

import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonObject;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;
import pl.sages.payment.domain.payment.PaymentService;
import pl.sages.payment.domain.payment.PaymentStatus;
import pl.sages.payment.infrastructure.bank.BankWorker;
import pl.sages.payment.support.BankTestResource;

@QuarkusTest
@QuarkusTestResource(BankTestResource.class)
class ExactlyOncePaymentTest {
    @Inject PaymentService payments;
    @Inject BankWorker worker;
    @Inject EntityManager em;

    @ConfigProperty(name = "bank.base-url")
    URI operator;

    @Test
    void duplicateAndConcurrentDeliveryCreateOneInboxPaymentAndBankCommand() throws Exception {
        UUID message = UUID.randomUUID();
        long order = 54321;
        var start = new CountDownLatch(1);
        Runnable delivery =
                () -> {
                    try {
                        start.await();
                        payments.register(message, order, 1234, "PLN");
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                };
        var first = CompletableFuture.runAsync(delivery);
        var second = CompletableFuture.runAsync(delivery);
        start.countDown();
        CompletableFuture.allOf(first, second).get(10, TimeUnit.SECONDS);
        payments.register(message, order, 1234, "PLN");
        assertEquals(1, count("processed_message", "message_id", message));
        assertEquals(1, count("payment", "order_id", order));
        assertEquals(1, count("bank_authorization_command", "order_id", order));
        assertThrows(
                IllegalArgumentException.class,
                () -> payments.register(message, order, 9999, "PLN"));
        assertEquals(1234, payments.find(order).orElseThrow().getAmount());
    }

    @Test
    void repeatedHttpAfterInterruptionUsesSameKeyAndOperatorChargesOnce() throws Exception {
        UUID message = UUID.randomUUID();
        long order = 65432;
        payments.register(message, order, 9007199254740993L, "USD");
        UUID command =
                (UUID)
                        em.createNativeQuery(
                                        "select command_id from bank_authorization_command where"
                                                + " order_id=:order")
                                .setParameter("order", order)
                                .getSingleResult();
        assertThrows(BankWorker.ControlledInterruption.class, () -> worker.dispatch(command, true));
        assertEquals("PENDING", status(command));
        assertEquals(PaymentStatus.PROCESSING, payments.find(order).orElseThrow().getStatus());
        var first = operatorResult(command);
        assertEquals(1, first.getInteger("effects"));
        assertEquals(1, first.getInteger("calls"));
        worker.dispatch(command, false);
        var repeated = operatorResult(command);
        assertEquals(first.getString("authorizationId"), repeated.getString("authorizationId"));
        assertEquals(command.toString(), repeated.getString("idempotencyKey"));
        assertEquals(1, repeated.getInteger("effects"));
        assertEquals(2, repeated.getInteger("calls"));
        assertEquals("SENT", status(command));
        assertEquals(PaymentStatus.SUCCESS, payments.find(order).orElseThrow().getStatus());
        worker.dispatch(command, false);
        assertEquals(2, operatorResult(command).getInteger("calls"));
    }

    private long count(String table, String column, Object value) {
        return ((Number)
                        em.createNativeQuery(
                                        "select count(*) from "
                                                + table
                                                + " where "
                                                + column
                                                + "=:value")
                                .setParameter("value", value)
                                .getSingleResult())
                .longValue();
    }

    private String status(UUID id) {
        return (String)
                em.createNativeQuery(
                                "select status from bank_authorization_command where"
                                        + " command_id=:id")
                        .setParameter("id", id)
                        .getSingleResult();
    }

    private JsonObject operatorResult(UUID id) throws Exception {
        var response =
                HttpClient.newHttpClient()
                        .send(
                                HttpRequest.newBuilder(operator.resolve("/authorizations/" + id))
                                        .build(),
                                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        return new JsonObject(response.body());
    }
}
