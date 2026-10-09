package pl.sages.payment.domain.payment;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PaymentService {
    private final EntityManager em;

    @Transactional
    public void register(UUID messageId, long orderId, long amount, String currency) {
        new Payment(messageId, orderId, amount, currency); // validate before inserting any record
        String hash = fingerprint(orderId, amount, currency);
        int added =
                em.createNativeQuery(
                                """
                                insert into processed_message(message_id,payload_hash,processed_at) values(:id,:hash,now())
                                on conflict(message_id) do nothing
                                """)
                        .setParameter("id", messageId)
                        .setParameter("hash", hash)
                        .executeUpdate();
        if (added == 0) {
            var existing = em.find(ProcessedMessage.class, messageId);
            if (!hash.equals(existing.payloadHash)) {
                throw new IllegalArgumentException("Message id reused for different payload");
            }
            return;
        }
        int created =
                em.createNativeQuery(
                                """
                                insert into payment(id,order_id,amount,currency,status,message_id)
                                values(nextval('payment_identifiers'),:order,:amount,:currency,'WAITING',:message)
                                on conflict(order_id) do nothing
                                """)
                        .setParameter("order", orderId)
                        .setParameter("amount", amount)
                        .setParameter("currency", currency)
                        .setParameter("message", messageId)
                        .executeUpdate();
        var payment = find(orderId).orElseThrow();
        if (payment.getAmount() != amount || !payment.getCurrency().equals(currency)) {
            throw new IllegalArgumentException("Conflicting payment");
        }
        if (created == 1) {
            em.persist(new BankAuthorizationCommand(orderId, amount, currency));
        }
    }

    @Transactional
    public Optional<Payment> find(long orderId) {
        return em.createQuery("from Payment where orderId=:order", Payment.class)
                .setParameter("order", orderId)
                .getResultStream()
                .findFirst();
    }

    private static String fingerprint(long order, long amount, String currency) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(
                                            (order + "|" + amount + "|" + currency)
                                                    .getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @Transactional
    public Progress progress(long orderId, long amount, String currency) {
        return describe(
                find(orderId).orElseThrow(jakarta.persistence.NoResultException::new),
                amount,
                currency);
    }

    private Progress describe(Payment payment, long amount, String currency) {
        if (payment.getAmount() != amount || !payment.getCurrency().equals(currency)) {
            throw new IllegalArgumentException("Request does not match the registered payment");
        }
        return new Progress(
                payment.getOrderId(),
                payment.getAmount(),
                payment.getCurrency(),
                payment.getStatus());
    }

    public record Progress(long orderId, long amount, String currency, PaymentStatus status) {
        public boolean terminal() {
            return status == PaymentStatus.SUCCESS || status == PaymentStatus.CANCELLED;
        }
    }
}
