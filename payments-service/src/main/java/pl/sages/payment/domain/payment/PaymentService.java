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
}
