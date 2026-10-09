package pl.sages.order;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotFoundException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import pl.sages.order.domain.order.Discount;
import pl.sages.order.domain.order.OrderCommandHandler;
import pl.sages.order.domain.order.OrderRepository;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;
import pl.sages.order.domain.order.command.AddOrderItemCommand;
import pl.sages.order.domain.order.command.ApplyDiscountCommand;
import pl.sages.order.domain.order.command.CreateOrderCommand;
import pl.sages.order.infrastructure.query.order.GetOrderQuery;
import pl.sages.order.infrastructure.query.order.OrderQueryService;
import pl.sages.order.infrastructure.query.order.ProjectionStore;
import pl.sages.order.infrastructure.query.order.ProjectionWorker;

@QuarkusTest
class CqrsProjectionTest {
    @Inject OrderCommandHandler commands;
    @Inject OrderQueryService queries;
    @Inject ProjectionStore views;
    @Inject ProjectionWorker worker;
    @Inject ObjectMapper json;
    @Inject OrderRepository orders;

    @Test
    void lagPauseAndRebuildPreserveAuthoritativeState() throws Exception {
        worker.enabled(false);
        var id = commands.handle(new CreateOrderCommand(210001L));
        commands.handle(
                new AddOrderItemCommand(
                        id, 1001L, new Quantity(2), new Price(9007199254740993L, "PLN")));
        assertThrows(NotFoundException.class, () -> views.get(id.id()));
        assertEquals(
                "18014398509481986",
                queries.handle(new GetOrderQuery(id.id())).order().subtotalPrice());
        long started = System.nanoTime();
        worker.enabled(true);
        try {
            long deadline = started + Duration.ofSeconds(5).toNanos();
            while (System.nanoTime() < deadline) {
                try {
                    views.get(id.id());
                    break;
                } catch (NotFoundException pending) {
                    Thread.sleep(20);
                }
            }
            assertEquals(
                    "9007199254740993",
                    views.get(id.id()).path("items").get(0).path("price").path("value").asText());
        } finally {
            worker.enabled(false);
        }
        long lagMillis = (System.nanoTime() - started) / 1_000_000;
        // A drain already in progress can finish after pause. Stabilize before the next command.
        while (views.drain() > 0) {}
        var before = views.get(id.id());
        commands.handle(new ApplyDiscountCommand(id, Discount.of(new BigDecimal("12.50"))));
        assertEquals(before, views.get(id.id()), "Paused projection retains the old view");
        assertEquals("12.50", queries.handle(new GetOrderQuery(id.id())).order().discount());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        commands.handle(
                                new AddOrderItemCommand(
                                        id, 1002L, new Quantity(1), new Price(1L, "USD"))));
        assertEquals(1, queries.handle(new GetOrderQuery(id.id())).items().size());
        while (views.drain() > 0) {}
        var expected = views.get(id.id());
        assertEquals("12.50", expected.path("order").path("discount").asText());
        views.rebuild();
        assertThrows(NotFoundException.class, () -> views.get(id.id()));
        assertTrue(QuarkusTransaction.requiringNew().call(() -> orders.findOne(id).isPresent()));
        while (views.drain() > 0) {}
        assertEquals(expected, views.get(id.id()), "Rebuild regenerates the exact read model");
        Files.createDirectories(Path.of("target", "cqrs"));
        Files.writeString(
                Path.of("target", "cqrs", "projection-evidence.json"),
                json.writerWithDefaultPrettyPrinter()
                        .writeValueAsString(
                                java.util.Map.of(
                                        "lagMs",
                                        lagMillis,
                                        "pausedView",
                                        before,
                                        "rebuiltView",
                                        expected)));
    }
}
