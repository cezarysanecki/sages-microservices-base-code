package pl.sages.payment.infrastructure.bank;

public record BankAuthorizationRequest(long orderId, String amount, String currency) {}
