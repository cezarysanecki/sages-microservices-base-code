package pl.sages.apigateway;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import pl.sages.apigateway.reporting.ParquetComparison;
import pl.sages.apigateway.reporting.ReportingSnapshot;

@QuarkusTest
@TestProfile(ReportingProfile.class)
@QuarkusTestResource(value = ReportingDatabases.class, restrictToAnnotatedClass = true)
class ReportingTest {
    @Inject ReportingSnapshot snapshot;
    @Inject ObjectMapper json;

    @Test
    void materializedJdbcSnapshotSurvivesSourcesAndFailedRefreshAndParquetUsesExactCurrencyGroups()
            throws Exception {
        given().post("/reports/snapshot").then().statusCode(204);
        var first = snapshot.report();
        assertEquals(2, first.rows().size());
        assertFalse(first.truncated());
        assertEquals("9007199254740993", first.rows().get(0).path("payment_amount").asText());
        assertTrue(first.rows().get(0).path("payment_amount").isTextual());
        ReportingDatabases.execute(
                ReportingDatabases.orders,
                "INSERT INTO orders VALUES(3,42,'2026-10-08',0,false,0)",
                "INSERT INTO order_items VALUES(3,3,1,2,101,'PLN')");
        ReportingDatabases.execute(
                ReportingDatabases.payments, "INSERT INTO payment VALUES(3,3,202,'PLN','SUCCESS')");
        assertEquals(first, snapshot.report(), "No refresh means no new source rows");
        given().post("/reports/snapshot").then().statusCode(204);
        var refreshed = snapshot.report();
        assertEquals(3, refreshed.rows().size());
        assertNotEquals(first.snapshotAt(), refreshed.snapshotAt());
        var docker = DockerClientFactory.instance().client();
        var sources =
                List.of(
                        ReportingDatabases.orders,
                        ReportingDatabases.payments,
                        ReportingDatabases.products);
        sources.forEach(db -> docker.pauseContainerCmd(db.getContainerId()).exec());
        try {
            assertEquals(refreshed, snapshot.report(), "Materialized reads must not need JDBC");
            given().post("/reports/snapshot").then().statusCode(503);
            assertEquals(
                    refreshed,
                    snapshot.report(),
                    "Failed refresh must retain the last complete snapshot");
            ParquetComparison.Result files = snapshot.compare();
            assertEquals(3, files.detailRows());
            assertEquals(2, files.summaryRows());
            assertTrue(files.detailBytes() > 0);
            assertTrue(files.summaryBytes() > 0);
            assertTrue(Files.isDirectory(Path.of(files.directory(), "detail")));
            assertTrue(Files.isDirectory(Path.of(files.directory(), "summary")));
            assertEquals(refreshed.snapshotAt(), files.snapshotAt());
        } finally {
            sources.forEach(db -> docker.unpauseContainerCmd(db.getContainerId()).exec());
        }
        // 100,000 valid positions: each order has one currency and total fits a signed long.
        ReportingDatabases.execute(
                ReportingDatabases.orders,
                "INSERT INTO orders SELECT 400000+i,42,'2026-10-08',0,false,0 FROM"
                        + " generate_series(0,999) i",
                "INSERT INTO order_items SELECT"
                    + " 400000+i,400000+i/100,1+i%100,3,9007199254740993,CASE WHEN (i/100)%2=0 THEN"
                    + " 'PLN' ELSE 'USD' END FROM generate_series(0,99999) i");
        ReportingDatabases.execute(
                ReportingDatabases.payments,
                "INSERT INTO payment SELECT 400000+i,400000+i,2702159776422297900,CASE WHEN i%2=0"
                        + " THEN 'PLN' ELSE 'USD' END,'SUCCESS' FROM generate_series(0,999) i");
        ReportingDatabases.execute(
                ReportingDatabases.products,
                "INSERT INTO product SELECT i,'Product '||i,9007199254740993,'PLN' FROM"
                        + " generate_series(3,100) i");
        snapshot.refresh();
        var large = snapshot.compare();
        assertEquals(100003, large.detailRows());
        assertEquals(200, large.summaryRows());
        BigInteger expected =
                BigInteger.valueOf(9007199254740993L).multiply(BigInteger.valueOf(1500));
        var product3Pln =
                large.rows().stream()
                        .map(
                                value -> {
                                    try {
                                        return json.readTree(value);
                                    } catch (Exception failure) {
                                        throw new IllegalStateException(failure);
                                    }
                                })
                        .filter(
                                row ->
                                        row.path("product_id").asLong() == 3
                                                && row.path("currency").asText().equals("PLN"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(expected.toString(), product3Pln.path("gross_amount").asText());
        assertTrue(
                new BigInteger(product3Pln.path("gross_amount").asText())
                                .compareTo(BigInteger.valueOf(Long.MAX_VALUE))
                        > 0);
        Files.createDirectories(Path.of("target", "reporting-evidence"));
        Files.writeString(
                Path.of("target", "reporting-evidence", "parquet-comparison.json"),
                json.writerWithDefaultPrettyPrinter().writeValueAsString(large));
        assertTrue(large.fullScanMedianMs() > 0);
        assertTrue(large.summaryMedianMs() > 0);
        // No speedup assertion: measured cost depends on machine and data.
    }
}
