package pl.sages.payment.infrastructure.bank;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import pl.sages.payment.domain.payment.BankAuthorizationCommand;
import pl.sages.payment.domain.payment.Payment;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class BankCommandStore {
    private final EntityManager em;

    @Transactional
    public List<UUID> pending() {
        return em.createQuery(
                        "select commandId from BankAuthorizationCommand where status='PENDING' and"
                                + " nextAttemptAt<=:now order by nextAttemptAt",
                        UUID.class)
                .setParameter("now", Instant.now())
                .setMaxResults(10)
                .getResultList();
    }

    @Transactional
    public Command load(UUID id) {
        var command = em.find(BankAuthorizationCommand.class, id);
        if (command == null || !command.status.equals("PENDING")) {
            return null;
        }
        em.createQuery("from Payment where orderId=:order", Payment.class)
                .setParameter("order", command.orderId)
                .setLockMode(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
                .getSingleResult()
                .markProcessing();
        return new Command(command.commandId, command.orderId, command.amount, command.currency);
    }

    @Transactional
    public void sent(UUID id, UUID authorizationId) {
        var command =
                em.find(
                        BankAuthorizationCommand.class,
                        id,
                        jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if (command.status.equals("SENT")) {
            if (!authorizationId.equals(command.authorizationId)) {
                throw new IllegalStateException("Operator changed authorization");
            }
            return;
        }
        command.authorizationId = authorizationId;
        command.status = "SENT";
        em.createQuery("from Payment where orderId=:order", Payment.class)
                .setParameter("order", command.orderId)
                .setLockMode(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
                .getSingleResult()
                .authorize();
    }

    @Transactional
    public void failed(UUID id) {
        var command = em.find(BankAuthorizationCommand.class, id);
        if (command != null && command.status.equals("PENDING")) {
            command.attempts++;
            command.nextAttemptAt = Instant.now().plusSeconds(Math.min(30, command.attempts));
        }
    }

    public record Command(UUID commandId, long orderId, long amount, String currency) {}
}
