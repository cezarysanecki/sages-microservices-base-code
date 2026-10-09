package pl.sages.payment.domain.payment;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import java.util.Optional;
import java.util.UUID;

@ApplicationScoped
public class PaymentService {
    private final EntityManager em;

    @Inject
    public PaymentService(EntityManager em) {
        this.em = em;
    }

    @Transactional
    public void register(UUID messageId, long orderId, long amount, String currency) {
        var existing = find(orderId);
        if (existing.isPresent()) {
            if (existing.get().getAmount() != amount
                    || !existing.get().getCurrency().equals(currency)) {
                throw new IllegalArgumentException(
                        "Payment already exists with a different amount");
            }
            return;
        }
        em.persist(new Payment(messageId, orderId, amount, currency));
    }

    @Transactional
    public Optional<Payment> find(long orderId) {
        return em.createQuery("from Payment where orderId=:order", Payment.class)
                .setParameter("order", orderId)
                .getResultStream()
                .findFirst();
    }

    @Transactional
    public Progress simulate(long orderId, long amount, String currency, PaymentStatus target) {
        var payment =
                em.createQuery("from Payment where orderId=:order", Payment.class)
                        .setParameter("order", orderId)
                        .setLockMode(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
                        .getResultStream()
                        .findFirst()
                        .orElseThrow(jakarta.persistence.NoResultException::new);
        describe(payment, amount, currency);
        if (payment.getStatus() == PaymentStatus.WAITING && target == PaymentStatus.PROCESSING) {
            payment.markProcessing();
        } else if (payment.getStatus() == PaymentStatus.PROCESSING
                && target == PaymentStatus.SUCCESS) {
            payment.authorize();
        }
        return describe(payment, amount, currency);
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
