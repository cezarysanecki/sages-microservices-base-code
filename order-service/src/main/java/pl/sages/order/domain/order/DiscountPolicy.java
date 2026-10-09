package pl.sages.order.domain.order;

public interface DiscountPolicy {

    boolean isApplicable(Order order);

    Discount calculateDiscount(Order order);
}
