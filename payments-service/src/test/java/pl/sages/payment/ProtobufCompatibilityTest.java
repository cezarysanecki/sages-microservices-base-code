package pl.sages.payment;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import pl.sages.payment.infrastructure.model.PaymentStatus;
import pl.sages.payment.infrastructure.model.Status;

class ProtobufCompatibilityTest {
    @Test
    void oldModelReadsNewWireAndPreservesUnknownField() throws Exception {
        var current =
                PaymentStatus.newBuilder()
                        .setOrderId(123)
                        .setLegacyStatus("SUCCESS")
                        .setCurrentStatus(Status.STATUS_SUCCESS)
                        .build();
        var old = pl.sages.payment.contract.legacy.PaymentStatus.parseFrom(current.toByteArray());
        assertEquals(123, old.getOrderId());
        assertEquals("SUCCESS", old.getLegacyStatus());
        assertTrue(old.getUnknownFields().hasField(3));
        assertEquals(
                Status.STATUS_SUCCESS,
                PaymentStatus.parseFrom(old.toByteArray()).getCurrentStatus());
    }

    @Test
    void newModelReadsOldWireAndDefaultsMissingEnum() throws Exception {
        var old =
                pl.sages.payment.contract.legacy.PaymentStatus.newBuilder()
                        .setOrderId(123)
                        .setLegacyStatus("WAITING")
                        .build();
        var current = PaymentStatus.parseFrom(old.toByteArray());
        assertEquals(123, current.getOrderId());
        assertEquals("WAITING", current.getLegacyStatus());
        assertEquals(Status.STATUS_UNSPECIFIED, current.getCurrentStatus());
    }
}
