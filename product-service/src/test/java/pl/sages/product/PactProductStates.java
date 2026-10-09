package pl.sages.product;

import au.com.dius.pact.provider.junitsupport.State;
import io.quarkus.arc.Arc;
import java.sql.DriverManager;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;

public abstract class PactProductStates {
    // State callbacks may execute outside Quarkus' CDI classloader. Capture the real JDBC URL in a
    // normal lifecycle callback.
    @BeforeEach
    void captureDatabase() throws SQLException {
        try (var connection = Arc.container().instance(DataSource.class).get().getConnection()) {
            System.setProperty("pact.local.jdbc.url", connection.getMetaData().getURL());
            System.setProperty("pact.local.jdbc.user", connection.getMetaData().getUserName());
        }
    }

    @State("product 1 exists")
    public void exists() throws SQLException {
        sql(
                "INSERT INTO product(id,name,price,currency,last_modified) VALUES(1,'Test"
                    + " product',9007199254740993,'USD',now()) ON CONFLICT(id) DO UPDATE SET"
                    + " name=excluded.name,price=excluded.price,currency=excluded.currency,last_modified=excluded.last_modified");
    }

    @State("product 1000000 does not exist")
    public void missing() throws SQLException {
        sql("DELETE FROM product WHERE id=1000000");
    }

    private void sql(String sql) throws SQLException {
        String url =
                System.getProperty(
                        "pact.state.jdbc.url", System.getProperty("pact.local.jdbc.url"));
        String user =
                System.getProperty(
                        "pact.state.jdbc.user", System.getProperty("pact.local.jdbc.user"));
        try (var connection =
                        DriverManager.getConnection(
                                url,
                                user,
                                System.getProperty("pact.state.jdbc.password", "quarkus"));
                var statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }
}
