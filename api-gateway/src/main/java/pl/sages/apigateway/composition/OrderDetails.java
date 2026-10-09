package pl.sages.apigateway.composition;

import java.util.List;

public record OrderDetails(OrderSummary order, List<Item> items, List<ProductDetails> products) {}
