package pl.sages.training;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;

/**
 * Only for earlier business scenarios with authorization explicitly disabled. No private key is
 * retained.
 */
final class RegressionSecurity {
    private static String location;

    static synchronized String publicKeyLocation() {
        if (location != null) {
            return location;
        }
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            var publicKey = generator.generateKeyPair().getPublic();
            Path file = Path.of("target", "regression-public.pem").toAbsolutePath();
            Files.createDirectories(file.getParent());
            Files.writeString(
                    file,
                    "-----BEGIN PUBLIC KEY-----\n"
                            + Base64.getMimeEncoder(64, new byte[] {'\n'})
                                    .encodeToString(publicKey.getEncoded())
                            + "\n-----END PUBLIC KEY-----\n");
            return location = file.toUri().toString();
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }
}
