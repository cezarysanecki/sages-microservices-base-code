package pl.sages.order;

import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.test.junit.QuarkusTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

@QuarkusTest
class KafkaTransactionsTest {
    @ConfigProperty(name = "kafka.bootstrap.servers")
    String bootstrap;

    @Test
    void abortedRecordExistsOnWireButReadCommittedConsumerOnlySeesCommittedRecord()
            throws Exception {
        String topic = "visibility-" + UUID.randomUUID();
        try (var admin = Admin.create(Map.of("bootstrap.servers", bootstrap))) {
            admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1)))
                    .all()
                    .get(10, TimeUnit.SECONDS);
        }
        var config = new HashMap<String, Object>();
        config.put("bootstrap.servers", bootstrap);
        config.put("transactional.id", "test-" + UUID.randomUUID());
        config.put("acks", "all");
        config.put("key.serializer", "org.apache.kafka.common.serialization.StringSerializer");
        config.put("value.serializer", "org.apache.kafka.common.serialization.StringSerializer");
        try (var producer = new KafkaProducer<String, String>(config)) {
            producer.initTransactions();
            producer.beginTransaction();
            // Waiting for metadata proves that the record reached the broker before abort.
            producer.send(new ProducerRecord<>(topic, "key", "ABORTED")).get(10, TimeUnit.SECONDS);
            producer.abortTransaction();
            producer.beginTransaction();
            producer.send(new ProducerRecord<>(topic, "key", "COMMITTED"))
                    .get(10, TimeUnit.SECONDS);
            producer.commitTransaction();
        }
        assertEquals(List.of("ABORTED", "COMMITTED"), read(topic, "read_uncommitted"));
        assertEquals(List.of("COMMITTED"), read(topic, "read_committed"));
    }

    private List<String> read(String topic, String isolation) {
        Map<String, Object> config =
                Map.of(
                        "bootstrap.servers",
                        bootstrap,
                        "isolation.level",
                        isolation,
                        "enable.auto.commit",
                        false,
                        "key.deserializer",
                        "org.apache.kafka.common.serialization.StringDeserializer",
                        "value.deserializer",
                        "org.apache.kafka.common.serialization.StringDeserializer");
        var values = new ArrayList<String>();
        var partition = new TopicPartition(topic, 0);
        try (var consumer = new KafkaConsumer<String, String>(config)) {
            consumer.assign(List.of(partition));
            consumer.seekToBeginning(List.of(partition));
            long end = consumer.endOffsets(List.of(partition)).get(partition);
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < deadline && consumer.position(partition) < end) {
                for (var record : consumer.poll(Duration.ofMillis(100))) {
                    values.add(record.value());
                }
            }
            assertTrue(consumer.position(partition) >= end, "Consumer did not reach log end");
        }
        return values;
    }
}
