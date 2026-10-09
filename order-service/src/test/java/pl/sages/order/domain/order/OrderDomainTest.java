package pl.sages.order.domain.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OrderDomainTest {
    private Order order() {
        return new Order(1L, LocalDate.of(2026, 10, 8));
    }

    private Price usd(long value) {
        return new Price(value, "USD");
    }

    @Test
    void sumsMinorUnitsAndAppliesDiscountWithoutCompounding() {
        Order order = order();
        order.addItem(1L, new Quantity(2), usd(5000));
        order.addItem(2L, new Quantity(1), usd(1000));
        assertEquals(11000, order.getSubtotalPrice());
        order.applyDiscount(Discount.of("10"));
        assertEquals(9900, order.getTotalPrice());
        assertEquals(9900, order.getTotalPrice());
        assertEquals(11000, order.getSubtotalPrice());
    }

    @Test
    void roundsPaymentOnceUsingHalfUp() {
        Order order = order();
        order.addItem(1L, new Quantity(1), usd(101));
        order.applyDiscount(Discount.of("50"));
        assertEquals(51, order.getTotalPrice());
        order.addItem(1L, new Quantity(2), usd(1));
        assertEquals(1, order.getTotalPrice());
    }

    @Test
    void replacesAnExistingProductInsteadOfDuplicatingIt() {
        Order order = order();
        order.addItem(1L, new Quantity(2), usd(5000));
        order.addItem(1L, new Quantity(3), usd(1000));
        assertEquals(1, order.getItems().size());
        assertEquals(3000, order.getSubtotalPrice());
        assertEquals(3, order.getItems().getFirst().getQuantity().value());
    }

    @Test
    void rejectsMixedCurrencyAndCurrencyChangeOfOnlyItemBeforeMutation() {
        Order order = order();
        order.addItem(1L, new Quantity(1), usd(5000));
        order.applyDiscount(Discount.of("10"));
        assertThrows(
                IllegalArgumentException.class,
                () -> order.addItem(2L, new Quantity(1), new Price(1000, "PLN")));
        assertThrows(
                IllegalArgumentException.class,
                () -> order.addItem(1L, new Quantity(1), new Price(1000, "PLN")));
        assertEquals(1, order.getItems().size());
        assertEquals(5000, order.getSubtotalPrice());
        assertEquals(4500, order.getTotalPrice());
    }

    @Test
    void clearsDiscountAndAllowsNewCurrencyAfterRemovingLastItem() {
        Order order = order();
        order.addItem(1L, new Quantity(1), usd(5000));
        order.applyDiscount(Discount.of("10"));
        assertTrue(order.removeItem(1L));
        assertFalse(order.removeItem(1L));
        assertEquals(0, order.getSubtotalPrice());
        assertEquals(0, order.getTotalPrice());
        assertEquals(Discount.NONE, order.getDiscount());
        order.addItem(2L, new Quantity(1), new Price(1000, "PLN"));
        assertEquals("PLN", order.currency());
        assertEquals(1000, order.getTotalPrice());
    }

    @Test
    void rejectsProductAndSumOverflowBeforeChangingAggregate() {
        Order order = order();
        order.addItem(1L, new Quantity(1), usd(Long.MAX_VALUE - 2));
        assertThrows(
                ArithmeticException.class,
                () -> order.addItem(2L, new Quantity(2), usd(Long.MAX_VALUE)));
        assertThrows(ArithmeticException.class, () -> order.addItem(2L, new Quantity(1), usd(3)));
        assertThrows(
                ArithmeticException.class,
                () -> order.addItem(1L, new Quantity(2), usd(Long.MAX_VALUE)));
        assertEquals(1, order.getItems().size());
        assertEquals(Long.MAX_VALUE - 2, order.getSubtotalPrice());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void rejectsNonPositiveQuantity(int value) {
        assertThrows(IllegalArgumentException.class, () -> new Quantity(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "100.01", "0.001", "NaN", "Infinity"})
    void rejectsInvalidDiscount(String value) {
        assertThrows(IllegalArgumentException.class, () -> Discount.of(value));
    }

    @Test
    void validatesMoneyAndIdentifiersWithoutRest() {
        assertThrows(IllegalArgumentException.class, () -> new Price(-1, "USD"));
        assertThrows(IllegalArgumentException.class, () -> new Price(1, "EUR"));
        assertThrows(IllegalArgumentException.class, () -> new Price(1, null));
        assertThrows(IllegalArgumentException.class, () -> new Order(0L));
        assertThrows(IllegalArgumentException.class, () -> Discount.of((BigDecimal) null));
        Order order = order();
        assertThrows(
                IllegalArgumentException.class, () -> order.addItem(0L, new Quantity(1), usd(1)));
        assertThrows(NullPointerException.class, () -> order.addItem(1L, null, usd(1)));
        assertThrows(NullPointerException.class, () -> order.addItem(1L, new Quantity(1), null));
        assertThrows(NullPointerException.class, () -> order.applyDiscount(null));
        assertEquals(0, order.getSubtotalPrice());
    }

    @Test
    void preservesLargeAmountsAndExactDiscountInJson() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        Price price = usd(9_007_199_254_740_993L);
        String json = mapper.writeValueAsString(price);
        assertTrue(json.contains("\"9007199254740993\""));
        assertEquals(price, mapper.readValue(json, Price.class));
        assertEquals(Discount.of("10"), Discount.of("10.00"));
        assertEquals("\"10.00\"", mapper.writeValueAsString(Discount.of("10.0")));
        assertEquals(Discount.of("10"), mapper.readValue("\"10.00\"", Discount.class));
        assertEquals(Discount.of("10"), mapper.readValue("10.0", Discount.class));
    }

    @Test
    void pricesCheckCurrencyAndArithmetic() {
        assertEquals(usd(300), usd(100).add(usd(200)));
        assertThrows(IllegalArgumentException.class, () -> usd(100).add(new Price(100, "PLN")));
        assertThrows(ArithmeticException.class, () -> usd(Long.MAX_VALUE).add(usd(1)));
        assertThrows(
                ArithmeticException.class, () -> usd(Long.MAX_VALUE).multiply(new Quantity(2)));
    }

    @Test
    void policiesUseOrderDateSubtotalAndCurrency() {
        SeasonalDiscountPolicy seasonal = new SeasonalDiscountPolicy();
        LargeOrderDiscountPolicy large = new LargeOrderDiscountPolicy();
        Order order = new Order(1L, LocalDate.of(2026, 12, 1));
        assertFalse(seasonal.isApplicable(order));
        order.addItem(1L, new Quantity(1), new Price(100_000, "PLN"));
        assertTrue(seasonal.isApplicable(order));
        assertTrue(large.isApplicable(order));
        assertEquals(Discount.of("10"), large.calculateDiscount(order));
        order.addItem(1L, new Quantity(2), new Price(100_000, "PLN"));
        assertEquals(Discount.of("20"), large.calculateDiscount(order));
        Order dollars = new Order(1L, LocalDate.of(2026, 11, 30));
        dollars.addItem(1L, new Quantity(1), usd(300_000));
        assertFalse(seasonal.isApplicable(dollars));
        assertFalse(large.isApplicable(dollars));
    }
}
