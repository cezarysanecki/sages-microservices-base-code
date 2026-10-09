package pl.sages.apigateway.composition;

import java.util.List;

public record CustomerDetails(long customerId, List<OrderDetails> orders, boolean partial) {}
