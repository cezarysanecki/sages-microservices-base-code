package pl.sages.apigateway;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.sql.DriverManager;
import java.util.Map;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.lifecycle.Startables;

public class ReportingDatabases implements QuarkusTestResourceLifecycleManager {
    static GenericContainer<?> orders;
    static GenericContainer<?> payments;
    static GenericContainer<?> products;

    private static GenericContainer<?> postgres() {
        return new GenericContainer<>("postgres:18.6")
                .withExposedPorts(5432)
                .withEnv("POSTGRES_DB", "workshop")
                .withEnv("POSTGRES_USER", "quarkus")
                .withEnv("POSTGRES_PASSWORD", "quarkus");
    }

    static String url(GenericContainer<?> db) {
        return "jdbc:postgresql://" + db.getHost() + ":" + db.getMappedPort(5432) + "/workshop";
    }

    static void execute(GenericContainer<?> db, String... statements) throws Exception {
        try (var connection = DriverManager.getConnection(url(db), "quarkus", "quarkus");
                var statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
    }

    public Map<String, String> start() {
        try {
            orders = postgres();
            payments = postgres();
            products = postgres();
            Startables.deepStart(orders, payments, products).join();
            execute(
                    orders,
                    "CREATE TABLE orders(id bigint PRIMARY KEY,customer_id bigint,order_date"
                            + " date,discount numeric(5,2),placed boolean,version bigint)",
                    "CREATE TABLE order_items(id bigint PRIMARY KEY,order_id bigint REFERENCES"
                            + " orders(id),product_id bigint,quantity integer,price bigint,currency"
                            + " varchar(3))",
                    "CREATE VIEW reporting_order_line AS SELECT order_id,product_id,quantity,price"
                            + " AS unit_price,currency FROM order_items",
                    "INSERT INTO orders"
                            + " VALUES(1,42,'2026-10-08',0,false,0),(2,43,'2026-10-08',0,false,0)",
                    "INSERT INTO order_items"
                            + " VALUES(1,1,1,1,9007199254740993,'PLN'),(2,2,2,2,251,'USD')");
            execute(
                    payments,
                    "CREATE TABLE payment(id bigint PRIMARY KEY,order_id bigint UNIQUE,amount"
                            + " bigint,currency varchar(3),status varchar(20))",
                    "INSERT INTO payment"
                        + " VALUES(1,1,9007199254740993,'PLN','SUCCESS'),(2,2,502,'USD','SUCCESS')");
            execute(
                    products,
                    "CREATE TABLE product(id bigint PRIMARY KEY,name varchar(255),price"
                            + " bigint,currency varchar(3))",
                    "INSERT INTO product"
                            + " VALUES(1,'First',9007199254740993,'PLN'),(2,'Second',251,'USD')");
            return Map.of(
                    "reporting.order.jdbc-url",
                    url(orders),
                    "reporting.payment.jdbc-url",
                    url(payments),
                    "reporting.product.jdbc-url",
                    url(products));
        } catch (Exception failure) {
            stop();
            throw new IllegalStateException(failure);
        }
    }

    public void stop() {
        if (products != null) {
            products.stop();
        }
        if (payments != null) {
            payments.stop();
        }
        if (orders != null) {
            orders.stop();
        }
    }
}
