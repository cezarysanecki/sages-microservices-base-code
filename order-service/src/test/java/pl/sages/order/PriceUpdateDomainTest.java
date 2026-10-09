package pl.sages.order;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;
import pl.sages.order.domain.order.Order;
import pl.sages.order.domain.order.Price;
import pl.sages.order.domain.order.Quantity;

class PriceUpdateDomainTest {
    @Test
    void overflowAndForeignCurrencyDoNotChangeAggregate() {
        var order = new Order(1234L);
        order.addItem(1001L, new Quantity(2), new Price(300, "PLN"));
        order.addItem(1002L, new Quantity(1), new Price(100, "PLN"));
        assertThrows(
                ArithmeticException.class,
                () ->
                        order.replacePrices(
                                Map.of(
                                        1001L,
                                        new Price(1, "PLN"),
                                        1002L,
                                        new Price(Long.MAX_VALUE, "PLN"))));
        assertEquals(700, order.getSubtotalPrice());
        assertFalse(order.replacePrices(Map.of(1001L, new Price(1, "USD"))));
        assertEquals(700, order.getSubtotalPrice());
        order.markPlaced();
        assertFalse(order.replacePrices(Map.of(1001L, new Price(1, "PLN"))));
        assertEquals(700, order.getSubtotalPrice());
    }
}
