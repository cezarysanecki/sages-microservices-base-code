package pl.sages.payment;

import static org.junit.jupiter.api.Assertions.*;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import pl.sages.payment.infrastructure.bank.BankWorker;
import pl.sages.payment.infrastructure.model.PaymentRequest;
import pl.sages.payment.infrastructure.model.PaymentServiceGrpc;
import pl.sages.payment.infrastructure.model.PaymentStatus;
import pl.sages.payment.infrastructure.model.Status;
import pl.sages.payment.support.BankTestResource;

@QuarkusTest
@QuarkusTestResource(BankTestResource.class)
class GrpcPaymentTest {
    @TestHTTPResource URI base;
    @jakarta.inject.Inject pl.sages.payment.domain.payment.PaymentService payments;
    @jakarta.inject.Inject BankWorker worker;
    @jakarta.inject.Inject jakarta.persistence.EntityManager em;

    private ManagedChannel channel() {
        return ManagedChannelBuilder.forAddress(base.getHost(), base.getPort())
                .usePlaintext()
                .build();
    }

    @Test
    void streamReflectsCommittedStatusesAndWaitsForBankConfirmation() throws Exception {
        long order = 12345;
        long amount = 9007199254740993L;
        payments.register(UUID.randomUUID(), order, amount, "USD");
        UUID command = command(order);
        var waiting = new CountDownLatch(1);
        var processing = new CountDownLatch(1);
        var channel = channel();
        try {
            var stub =
                    PaymentServiceGrpc.newBlockingStub(channel)
                            .withDeadlineAfter(10, TimeUnit.SECONDS);
            var request =
                    PaymentRequest.newBuilder()
                            .setOrderId(order)
                            .setAmount(amount)
                            .setCurrency("USD")
                            .build();
            var completion =
                    CompletableFuture.supplyAsync(
                            () -> {
                                var replies = new ArrayList<PaymentStatus>();
                                stub.processPayment(request)
                                        .forEachRemaining(
                                                reply -> {
                                                    replies.add(reply);
                                                    if (reply.getCurrentStatus()
                                                            == Status.STATUS_WAITING)
                                                        waiting.countDown();
                                                    if (reply.getCurrentStatus()
                                                            == Status.STATUS_PROCESSING)
                                                        processing.countDown();
                                                });
                                return replies;
                            });
            assertTrue(waiting.await(5, TimeUnit.SECONDS));
            assertEquals("WAITING", persistedStatus(order));
            assertThrows(
                    BankWorker.ControlledInterruption.class, () -> worker.dispatch(command, true));
            assertEquals("PROCESSING", persistedStatus(order));
            assertTrue(processing.await(5, TimeUnit.SECONDS));
            assertFalse(completion.isDone(), "An unconfirmed bank result must not become SUCCESS");
            worker.dispatch(command, false);
            var replies = completion.get(5, TimeUnit.SECONDS);
            assertEquals(
                    List.of(Status.STATUS_WAITING, Status.STATUS_PROCESSING, Status.STATUS_SUCCESS),
                    replies.stream().map(PaymentStatus::getCurrentStatus).toList());
            assertEquals("SUCCESS", persistedStatus(order));
            replies.forEach(
                    reply -> {
                        assertEquals(order, reply.getOrderId());
                        assertEquals(amount, reply.getAmount());
                        assertEquals("USD", reply.getCurrency());
                    });
            var repeated = new ArrayList<PaymentStatus>();
            stub.processPayment(request).forEachRemaining(repeated::add);
            assertEquals(
                    List.of(Status.STATUS_SUCCESS),
                    repeated.stream().map(PaymentStatus::getCurrentStatus).toList());
            assertEquals("SUCCESS", persistedStatus(order));
        } finally {
            channel.shutdownNow();
            assertTrue(channel.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    private UUID command(long order) {
        return (UUID)
                em.createNativeQuery(
                                "select command_id from bank_authorization_command where"
                                        + " order_id=:order")
                        .setParameter("order", order)
                        .getSingleResult();
    }

    @Test
    void oldRequestWithoutCurrencyKeepsPlnDefault() throws Exception {
        payments.register(UUID.randomUUID(), 123, 100, "PLN");
        worker.dispatch(command(123), false);
        var channel = channel();
        try {
            var stub =
                    PaymentServiceGrpc.newBlockingStub(channel)
                            .withDeadlineAfter(5, TimeUnit.SECONDS);
            var replies =
                    stub.processPayment(
                            PaymentRequest.newBuilder().setOrderId(123).setAmount(100).build());
            while (replies.hasNext()) {
                assertEquals("PLN", replies.next().getCurrency());
            }
        } finally {
            channel.shutdownNow();
            channel.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void invalidRequestReturnsGrpcInvalidArgument() throws Exception {
        var channel = channel();
        try {
            var stub =
                    PaymentServiceGrpc.newBlockingStub(channel)
                            .withDeadlineAfter(5, TimeUnit.SECONDS);
            var failure =
                    assertThrows(
                            StatusRuntimeException.class,
                            () ->
                                    stub.processPayment(
                                                    PaymentRequest.newBuilder()
                                                            .setOrderId(123)
                                                            .setAmount(-1)
                                                            .build())
                                            .hasNext());
            assertEquals(io.grpc.Status.Code.INVALID_ARGUMENT, failure.getStatus().getCode());
        } finally {
            channel.shutdownNow();
            channel.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private String persistedStatus(long order) {
        return io.restassured.RestAssured.get("/payments/order/" + order)
                .then()
                .statusCode(200)
                .extract()
                .path("status");
    }

    @Test
    void missingPaymentReturnsNotFound() throws Exception {
        var channel = channel();
        try {
            var failure =
                    assertThrows(
                            StatusRuntimeException.class,
                            () ->
                                    PaymentServiceGrpc.newBlockingStub(channel)
                                            .withDeadlineAfter(5, TimeUnit.SECONDS)
                                            .processPayment(
                                                    PaymentRequest.newBuilder()
                                                            .setOrderId(7654321)
                                                            .setAmount(100)
                                                            .build())
                                            .hasNext());
            assertEquals(io.grpc.Status.Code.NOT_FOUND, failure.getStatus().getCode());
            assertTrue(payments.find(7654321).isEmpty());
        } finally {
            channel.shutdownNow();
            channel.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void mismatchingAmountOrCurrencyCannotChangeRegisteredPayment() throws Exception {
        long order = 1234500;
        payments.register(UUID.randomUUID(), order, 100, "PLN");
        var channel = channel();
        try {
            var stub =
                    PaymentServiceGrpc.newBlockingStub(channel)
                            .withDeadlineAfter(5, TimeUnit.SECONDS);
            for (var request :
                    List.of(
                            PaymentRequest.newBuilder()
                                    .setOrderId(order)
                                    .setAmount(101)
                                    .setCurrency("PLN")
                                    .build(),
                            PaymentRequest.newBuilder()
                                    .setOrderId(order)
                                    .setAmount(100)
                                    .setCurrency("USD")
                                    .build())) {
                var failure =
                        assertThrows(
                                StatusRuntimeException.class,
                                () -> stub.processPayment(request).hasNext());
                assertEquals(
                        io.grpc.Status.Code.FAILED_PRECONDITION, failure.getStatus().getCode());
                assertEquals("WAITING", persistedStatus(order));
            }
        } finally {
            channel.shutdownNow();
            channel.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void clientDeadlineDoesNotConfirmOrCancelPendingPayment() throws Exception {
        long order = 1234560;
        payments.register(UUID.randomUUID(), order, 100, "PLN");
        var channel = channel();
        try {
            var failure =
                    assertThrows(
                            StatusRuntimeException.class,
                            () ->
                                    PaymentServiceGrpc.newBlockingStub(channel)
                                            .withDeadlineAfter(300, TimeUnit.MILLISECONDS)
                                            .processPayment(
                                                    PaymentRequest.newBuilder()
                                                            .setOrderId(order)
                                                            .setAmount(100)
                                                            .build())
                                            .forEachRemaining(
                                                    reply ->
                                                            assertEquals(
                                                                    Status.STATUS_WAITING,
                                                                    reply.getCurrentStatus())));
            assertEquals(io.grpc.Status.Code.DEADLINE_EXCEEDED, failure.getStatus().getCode());
            assertEquals("WAITING", persistedStatus(order));
            worker.dispatch(command(order), false);
            assertEquals("SUCCESS", persistedStatus(order));
        } finally {
            channel.shutdownNow();
            channel.awaitTermination(5, TimeUnit.SECONDS);
        }
    }
}
