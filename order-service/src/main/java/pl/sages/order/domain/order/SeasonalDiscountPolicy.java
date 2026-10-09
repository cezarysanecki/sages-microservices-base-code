package pl.sages.order.domain.order;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.LocalDate;

@ApplicationScoped
class SeasonalDiscountPolicy implements DiscountPolicy {

    @Override
    public boolean isApplicable(Order order) {
        return !order.getOrderDate().isBefore(LocalDate.of(2026, 12, 1))
                && !order.getOrderDate().isAfter(LocalDate.of(2026, 12, 31))
                && order.getSubtotalPrice() > 0;
    }

    @Override
    public Discount calculateDiscount(Order order) {
        return Discount.of("10");
    }
}
