package pl.sages.apigateway.composition;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;

@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class CompositionMapper {
    private final ObjectMapper json;

    public List<FullOrder> readOrders(byte[] body) throws IOException {
        return json.readValue(body, new TypeReference<>() {});
    }

    public ProductTransport readProduct(byte[] body) throws IOException {
        return json.readValue(body, ProductTransport.class);
    }

    public ProductDetails toProductDetails(long id, ProductTransport product) {
        return new ProductDetails(
                id, product.name(), product.price(), product.currency(), "AVAILABLE");
    }

    public CustomerDetails toCustomerDetails(
            long customerId, List<FullOrder> orders, Map<Long, ProductDetails> products) {
        List<OrderDetails> details =
                orders.stream().map(order -> toOrderDetails(order, products)).toList();
        boolean partial =
                products.values().stream()
                        .anyMatch(product -> !product.status().equals("AVAILABLE"));
        return new CustomerDetails(customerId, details, partial);
    }

    private OrderDetails toOrderDetails(FullOrder order, Map<Long, ProductDetails> products) {
        List<ProductDetails> details =
                order.items().stream().map(item -> products.get(item.productId())).toList();
        return new OrderDetails(order.order(), order.items(), details);
    }
}
