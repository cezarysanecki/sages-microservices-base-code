package pl.sages.apigateway.composition;

public record ProductDetails(
        Long productId, String name, String price, String currency, String status) {
    public static ProductDetails unavailable(long id) {
        return new ProductDetails(id, null, null, null, "UNAVAILABLE");
    }
}
