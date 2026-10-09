package pl.sages.apigateway.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.ServiceUnavailableException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
@Slf4j
public class ReportingSnapshot {
    private final ObjectMapper json;
    private final String orderUrl;
    private final String paymentUrl;
    private final String productUrl;
    private final String user;
    private final String password;
    private final Path directory;
    private final boolean enabled;
    private final boolean ui;
    private final ReentrantLock snapshotLock = new ReentrantLock(true);
    private SparkSession spark;
    private Snapshot current;

    public ReportingSnapshot(
            ObjectMapper json,
            @ConfigProperty(name = "reporting.order.jdbc-url") String orderUrl,
            @ConfigProperty(name = "reporting.payment.jdbc-url") String paymentUrl,
            @ConfigProperty(name = "reporting.product.jdbc-url") String productUrl,
            @ConfigProperty(name = "reporting.jdbc-user") String user,
            @ConfigProperty(name = "reporting.jdbc-password") String password,
            @ConfigProperty(name = "reporting.directory") String directory,
            @ConfigProperty(name = "reporting.enabled") boolean enabled,
            @ConfigProperty(name = "reporting.spark-ui") boolean ui) {
        this.json = json;
        this.orderUrl = orderUrl;
        this.paymentUrl = paymentUrl;
        this.productUrl = productUrl;
        this.user = user;
        this.password = password;
        this.directory = Path.of(directory).toAbsolutePath();
        this.enabled = enabled;
        this.ui = ui;
    }

    private void acquireSnapshot() {
        try {
            if (!snapshotLock.tryLock(1, TimeUnit.SECONDS)) {
                throw new ServiceUnavailableException("Reporting snapshot busy", 1L);
            }
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new ServiceUnavailableException(
                    "Interrupted waiting for reporting snapshot", 1L, failure);
        }
    }

    private void engine() {
        if (!enabled) {
            throw new ServiceUnavailableException("Enable the reporting profile");
        }
        if (spark != null) {
            return;
        }
        spark =
                SparkSession.builder()
                        .appName("Workshop reporting")
                        .master("local[2]")
                        .config("spark.driver.host", "127.0.0.1")
                        .config("spark.driver.bindAddress", "127.0.0.1")
                        .config("spark.sql.shuffle.partitions", "4")
                        .config("spark.ui.enabled", Boolean.toString(ui))
                        .getOrCreate();
        spark.sparkContext().setLogLevel("WARN");
        try {
            Files.createDirectories(directory.resolve("checkpoints"));
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
        spark.sparkContext().setCheckpointDir(directory.resolve("checkpoints").toString());
    }

    public Instant refresh() {
        acquireSnapshot();
        try {
            engine();
            String prefix = "snapshot_" + UUID.randomUUID().toString().replace("-", "");
            var datasets = new ArrayList<Dataset<Row>>();
            var views = new ArrayList<String>();
            Snapshot next;
            try {
                // Checkpoint materializes a fresh JDBC read and severs its lineage. Subsequent
                // reports
                // cannot reread JDBC.
                Dataset<Row> orders = read(orderUrl, "orders").checkpoint(true).cache();
                datasets.add(orders);
                Dataset<Row> lines =
                        read(orderUrl, "reporting_order_line").checkpoint(true).cache();
                datasets.add(lines);
                Dataset<Row> payments = read(paymentUrl, "payment").checkpoint(true).cache();
                datasets.add(payments);
                Dataset<Row> products = read(productUrl, "product").checkpoint(true).cache();
                datasets.add(products);
                datasets.forEach(Dataset::count);
                String[] names = {"orders", "order_lines", "payments", "products"};
                for (int i = 0; i < names.length; i++) {
                    String name = prefix + "_" + names[i];
                    datasets.get(i).createOrReplaceTempView(name);
                    views.add(name);
                }
                next =
                        new Snapshot(
                                prefix, Instant.now(), List.copyOf(datasets), List.copyOf(views));
                // Analyze the report before publishing, catching incompatible source schemas.
                reportFrame(next).schema();

            } catch (Exception failure) {
                datasets.forEach(dataset -> dataset.unpersist(false));
                views.forEach(view -> spark.catalog().dropTempView(view));
                throw new IllegalStateException("Snapshot could not be materialized", failure);
            }
            Snapshot previous = current;
            current = next;
            if (previous != null) {
                try {
                    dispose(previous);
                } catch (RuntimeException cleanup) {
                    log.warn("Old snapshot cleanup failed", cleanup);
                }
            }
            return current.at();

        } finally {
            snapshotLock.unlock();
        }
    }

    private Dataset<Row> read(String url, String table) {
        return spark.read()
                .format("jdbc")
                .option("url", url)
                .option("dbtable", table)
                .option("user", user)
                .option("password", password)
                .option("queryTimeout", "5")
                .option("connectTimeout", "2")
                .option("socketTimeout", "2")
                .load();
    }

    private Dataset<Row> reportFrame(Snapshot snapshot) {
        String p = snapshot.prefix();
        return spark.sql(
                """
                SELECT o.id AS order_id, p.id AS product_id, p.name AS product_name,
                       l.quantity AS quantity, CAST(pay.amount AS STRING) AS payment_amount,
                       pay.currency AS payment_currency, pay.status AS payment_status
                  FROM %s_orders o JOIN %s_order_lines l ON l.order_id=o.id
                  JOIN %s_products p ON p.id=l.product_id JOIN %s_payments pay ON pay.order_id=o.id
                 WHERE pay.amount > 100 ORDER BY o.id,p.id
                """
                        .formatted(p, p, p, p));
    }

    public Report report() {
        acquireSnapshot();
        try {
            if (current == null) {
                refresh();
            }
            List<JsonNode> rows =
                    reportFrame(current).limit(1001).toJSON().collectAsList().stream()
                            .map(this::parse)
                            .toList();
            return new Report(
                    current.at(),
                    List.copyOf(rows.subList(0, Math.min(1000, rows.size()))),
                    rows.size() > 1000,
                    1000);

        } finally {
            snapshotLock.unlock();
        }
    }

    public ParquetComparison.Result compare() throws IOException {
        acquireSnapshot();
        try {
            if (current == null) {
                refresh();
            }
            Dataset<Row> facts =
                    spark.sql(
                            """
                            SELECT order_id,product_id,currency,CAST(quantity AS BIGINT) AS quantity,
                                   CAST(unit_price AS DECIMAL(38,0))*quantity AS gross_amount
                              FROM %s_order_lines
                            """
                                    .formatted(current.prefix()));
            return new ParquetComparison(spark, directory).run(facts, current.at());

        } finally {
            snapshotLock.unlock();
        }
    }

    private JsonNode parse(String value) {
        try {
            return json.readTree(value);
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private void dispose(Snapshot snapshot) {
        snapshot.views().forEach(view -> spark.catalog().dropTempView(view));
        snapshot.datasets().forEach(dataset -> dataset.unpersist(false));
    }

    @PreDestroy
    void stop() {
        // Shutdown must wait for users of Spark before disposing their snapshot.
        snapshotLock.lock();
        try {
            if (current != null) {
                dispose(current);
            }
            if (spark != null) {
                spark.stop();
            }
        } finally {
            snapshotLock.unlock();
        }
    }

    private record Snapshot(
            String prefix, Instant at, List<Dataset<Row>> datasets, List<String> views) {}

    public record Report(Instant snapshotAt, List<JsonNode> rows, boolean truncated, int limit) {}
}
