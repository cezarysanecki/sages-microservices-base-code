import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;

/** Local laboratory signer. The private key never enters an application or its image. */
class JwtToken {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException(
                    "Usage: java fixtures/JwtToken.java private-key.pem customer-id"
                            + " USER|ADMIN|VIEWER");
        }
        long customer = Long.parseLong(args[1]);
        String role = args[2];
        if (customer <= 0 || !Set.of("USER", "ADMIN", "VIEWER").contains(role)) {
            throw new IllegalArgumentException("Invalid identity or role");
        }
        String pem =
                Files.readString(Path.of(args[0]))
                        .replace("-----BEGIN PRIVATE KEY-----", "")
                        .replace("-----END PRIVATE KEY-----", "")
                        .replaceAll("\\s", "");
        var key =
                KeyFactory.getInstance("RSA")
                        .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
        long now = Instant.now().getEpochSecond();
        String claims =
                """
                {"sub":"customer-%d","upn":"customer-%d","customer_id":%d,"groups":["%s"],"iss":"api-gateway","aud":["training-api"],"iat":%d,"exp":%d}
                """
                        .formatted(customer, customer, customer, role, now, now + 300);
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String content =
                encoder.encodeToString(
                                "{\"alg\":\"RS256\",\"typ\":\"JWT\"}"
                                        .getBytes(StandardCharsets.UTF_8))
                        + "."
                        + encoder.encodeToString(claims.getBytes(StandardCharsets.UTF_8));
        var signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(key);
        signer.update(content.getBytes(StandardCharsets.US_ASCII));
        System.out.println(content + "." + encoder.encodeToString(signer.sign()));
    }
}
