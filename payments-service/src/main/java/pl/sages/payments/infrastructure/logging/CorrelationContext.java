package pl.sages.payments.infrastructure.logging;

import jakarta.enterprise.context.RequestScoped;
import java.util.UUID;

@RequestScoped
public class CorrelationContext {
    private String id;

    public void accept(String supplied) {
        id =
                supplied != null && supplied.matches("[A-Za-z0-9._-]{1,64}")
                        ? supplied
                        : UUID.randomUUID().toString();
    }

    public String id() {
        if (id == null) {
            accept(null);
        }
        return id;
    }
}
