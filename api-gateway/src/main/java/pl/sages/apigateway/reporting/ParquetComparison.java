package pl.sages.apigateway.reporting;

import static org.apache.spark.sql.functions.sum;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;

public class ParquetComparison {
    private final SparkSession spark;
    private final Path exportDirectory;

    public ParquetComparison(SparkSession spark, Path exportDirectory) {
        this.spark = spark;
        this.exportDirectory = exportDirectory;
    }

    public Result run(Dataset<Row> facts, Instant snapshotAt) throws IOException {
        Path directory = exportDirectory.resolve(UUID.randomUUID().toString()).toAbsolutePath();
        Path detailPath = directory.resolve("detail");
        Path summaryPath = directory.resolve("summary");

        // Each invocation creates a separate immutable export. No existing files are overwritten.
        long started = System.nanoTime();
        facts.repartition(4)
                .write()
                .mode("errorifexists")
                .option("compression", "snappy")
                .parquet(detailPath.toString());
        double exportMs = elapsed(started);
        Dataset<Row> detail = spark.read().parquet(detailPath.toString());

        started = System.nanoTime();
        aggregate(detail)
                .write()
                .mode("errorifexists")
                .option("compression", "snappy")
                .parquet(summaryPath.toString());
        double buildSummaryMs = elapsed(started);
        Dataset<Row> summary = spark.read().parquet(summaryPath.toString());

        // Explain refers to the two actual file reads, not the cached JDBC views.
        Dataset<Row> fullReport = ordered(aggregate(detail));
        Dataset<Row> summaryReport = ordered(summary);
        fullReport.explain("formatted");
        summaryReport.explain("formatted");
        List<String> expected = fullReport.toJSON().collectAsList();
        if (!expected.equals(summaryReport.toJSON().collectAsList())) {
            throw new IllegalStateException("Reports differ for the same snapshot");
        }

        // No persist/cache on these datasets. Alternate order to reduce warm-up bias.
        double[] fullTimes = new double[5];
        double[] summaryTimes = new double[5];
        for (int i = 0; i < 8; i++) {
            double full;
            double preaggregated;
            if (i % 2 == 0) {
                full = measure(fullReport, "full-" + i, expected);
                preaggregated = measure(summaryReport, "summary-" + i, expected);
            } else {
                preaggregated = measure(summaryReport, "summary-" + i, expected);
                full = measure(fullReport, "full-" + i, expected);
            }
            // First three rounds are warm-up, remaining five are measured.
            if (i >= 3) {
                fullTimes[i - 3] = full;
                summaryTimes[i - 3] = preaggregated;
            }
        }
        return new Result(
                snapshotAt,
                directory.toString(),
                detail.count(),
                summary.count(),
                parquetBytes(detailPath),
                parquetBytes(summaryPath),
                exportMs,
                buildSummaryMs,
                median(fullTimes),
                median(summaryTimes),
                List.copyOf(expected));
    }

    private static Dataset<Row> aggregate(Dataset<Row> input) {
        return input.groupBy("product_id", "currency")
                .agg(sum("quantity").alias("quantity"), sum("gross_amount").alias("gross_amount"));
    }

    private static Dataset<Row> ordered(Dataset<Row> input) {
        // Money remains exact in the JSON contract consumed by a browser.
        return input.selectExpr(
                        "product_id",
                        "currency",
                        "quantity",
                        "CAST(gross_amount AS STRING) AS gross_amount")
                .orderBy("product_id", "currency");
    }

    private double measure(Dataset<Row> report, String group, List<String> expected) {
        spark.sparkContext().setJobGroup(group, "Parquet comparison: " + group, false);
        try {
            long started = System.nanoTime();
            List<String> rows = report.toJSON().collectAsList(); // action, not merely a lazy plan
            double millis = elapsed(started);
            if (!expected.equals(rows)) {
                throw new IllegalStateException("Report changed during benchmark");
            }
            return millis;
        } finally {
            spark.sparkContext().clearJobGroup();
        }
    }

    private static double elapsed(long started) {
        return (System.nanoTime() - started) / 1_000_000.0;
    }

    private static double median(double[] values) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    private static long parquetBytes(Path directory) throws IOException {
        try (var paths = Files.walk(directory)) {
            long total = 0;
            for (Path path : paths.filter(p -> p.toString().endsWith(".parquet")).toList()) {
                total = Math.addExact(total, Files.size(path));
            }
            return total;
        }
    }

    public record Result(
            Instant snapshotAt,
            String directory,
            long detailRows,
            long summaryRows,
            long detailBytes,
            long summaryBytes,
            double exportMs,
            double buildSummaryMs,
            double fullScanMedianMs,
            double summaryMedianMs,
            List<String> rows) {}
}
