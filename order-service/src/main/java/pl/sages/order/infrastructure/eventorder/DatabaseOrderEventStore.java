package pl.sages.order.infrastructure.eventorder;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import pl.sages.order.domain.eventorder.EventOrder;
import pl.sages.order.domain.eventorder.OrderEvent;
import pl.sages.order.domain.eventorder.OrderEventStore;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class DatabaseOrderEventStore implements OrderEventStore {
    private final EntityManager em;
    private final ObjectMapper json;

    @Override
    @Transactional
    public EventOrder.Recorded create(long customerId) {
        if (customerId <= 0) {
            throw new IllegalArgumentException("Positive customer required");
        }
        var head = new EventOrderStream();
        head.version = 1;
        em.persist(head);
        em.flush();
        var event =
                new EventOrder.Recorded(
                        UUID.randomUUID(),
                        head.id,
                        1,
                        Instant.now(),
                        1,
                        new OrderEvent.Created(customerId, LocalDate.now(ZoneOffset.UTC)));
        persist(event);
        return event;
    }

    @Override
    @Transactional
    public Loaded load(long orderId, boolean fullReplay) {
        var heads =
                em.createNativeQuery(
                                "SELECT stream_version FROM event_order_stream WHERE order_id=:id",
                                Long.class)
                        .setParameter("id", orderId)
                        .getResultList();
        if (heads.isEmpty()) {
            throw new Missing();
        }
        long head = ((Number) heads.getFirst()).longValue();
        EventOrder.State snapshot = null;
        if (!fullReplay) {
            var row = em.find(StoredOrderSnapshot.class, orderId);
            if (row != null
                    && row.schemaVersion == 1
                    && row.version <= head
                    && checksum(row.payload).equals(row.checksum)) {
                try {
                    var candidate = json.readValue(row.payload, EventOrder.State.class);
                    if (candidate.orderId() == orderId && candidate.version() == row.version) {
                        snapshot = candidate;
                    }
                } catch (JsonProcessingException | IllegalArgumentException invalid) {
                    /* snapshots are disposable accelerators */
                }
            }
        }
        long after = snapshot == null ? 0 : snapshot.version();
        List<StoredOrderEvent> rows =
                em.createQuery(
                                "FROM StoredOrderEvent WHERE orderId=:id AND version>:after AND"
                                        + " version<=:head ORDER BY version",
                                StoredOrderEvent.class)
                        .setParameter("id", orderId)
                        .setParameter("after", after)
                        .setParameter("head", head)
                        .getResultList();
        var state = EventOrder.replay(snapshot, rows.stream().map(this::decode).toList());
        if (state.version() != head) {
            throw new IllegalStateException("Incomplete event stream");
        }
        return new Loaded(state, rows.size(), snapshot != null);
    }

    @Override
    @Transactional
    public EventOrder.Recorded append(long id, long expected, OrderEvent event) {
        var loaded = load(id, false);
        if (loaded.state().version() != expected) {
            throw new Conflict();
        }
        var recorded =
                new EventOrder.Recorded(
                        UUID.randomUUID(), id, Math.addExact(expected, 1), Instant.now(), 1, event);
        EventOrder.apply(loaded.state(), recorded); // validate before acquiring the write lock
        int updated =
                em.createNativeQuery(
                                "UPDATE event_order_stream SET stream_version=stream_version+1"
                                        + " WHERE order_id=:id AND stream_version=:expected")
                        .setParameter("id", id)
                        .setParameter("expected", expected)
                        .executeUpdate();
        if (updated != 1) {
            throw new Conflict();
        }
        persist(recorded);
        em.flush();
        return recorded;
    }

    @Override
    @Transactional
    public void snapshot(EventOrder.State state) {
        var version =
                em.createNativeQuery(
                                "SELECT stream_version FROM event_order_stream WHERE order_id=:id"
                                        + " FOR UPDATE",
                                Long.class)
                        .setParameter("id", state.orderId())
                        .getResultList();
        if (version.isEmpty()) {
            throw new Missing();
        }
        if (((Number) version.getFirst()).longValue() != state.version()) {
            throw new Conflict();
        }
        // Never accept an arbitrary caller-supplied state as a trusted snapshot.
        var canonical = load(state.orderId(), true).state();
        if (!canonical.equals(state)) {
            throw new IllegalArgumentException("Snapshot must match full replay");
        }
        String payload = encode(state);
        em.createNativeQuery(
                        "INSERT INTO"
                            + " event_order_snapshot(order_id,stream_version,schema_version,checksum,payload)"
                            + " VALUES(:id,:version,1,:checksum,:payload) ON CONFLICT(order_id) DO"
                            + " UPDATE SET"
                            + " stream_version=excluded.stream_version,schema_version=1,checksum=excluded.checksum,payload=excluded.payload")
                .setParameter("id", state.orderId())
                .setParameter("version", state.version())
                .setParameter("checksum", checksum(payload))
                .setParameter("payload", payload)
                .executeUpdate();
    }

    private void persist(EventOrder.Recorded event) {
        em.persist(StoredOrderEvent.from(event));
    }

    private EventOrder.Recorded decode(StoredOrderEvent row) {
        if (row.schemaVersion != 1) {
            throw new IllegalStateException("Unsupported event schema: " + row.schemaVersion);
        }
        return new EventOrder.Recorded(
                row.id,
                row.orderId,
                row.version,
                row.occurredAt,
                row.schemaVersion,
                row.toDomain());
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Cannot encode event state", invalid);
        }
    }

    private static String checksum(String payload) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
