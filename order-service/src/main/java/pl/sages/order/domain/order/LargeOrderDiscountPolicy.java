package pl.sages.order.domain.order;

import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
class LargeOrderDiscountPolicy implements DiscountPolicy {

    @Override
    public boolean isApplicable(Order order) {
        return "PLN".equals(order.currency()) && order.getSubtotalPrice() >= 100_000;
    }

    @Override
    public Discount calculateDiscount(Order order) {
        return Discount.of(order.getSubtotalPrice() >= 200_000 ? "20" : "10");
    }
}
