package shawarma.common.security;

import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** Настраивает подпись и проверку JWT, а также Argon2id для паролей. */
@Configuration(proxyBeanMethods = false)
public class JwtConfiguration {

    private static final int MIN_SECRET_BYTES = 32;
    // Часовые JWT, выданные до перехода на refresh-сессии, действуют до их исходного срока.
    private static final int MAX_ACCEPTED_LIFETIME_SECONDS = 3600;

    @Bean
    @SuppressWarnings("PMD.PreserveStackTrace") // Сообщение декодера может содержать символ из секрета.
    SecretKey jwtSecretKey(@Value("${security.jwt.secret}") String encodedSecret) {
        byte[] secret;
        try {
            secret = Base64.getDecoder().decode(encodedSecret);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("JWT_SECRET должен быть в формате Base64");
        }
        if (secret.length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException(
                    "JWT_SECRET должен содержать не менее " + MIN_SECRET_BYTES + " случайных байт в Base64");
        }
        return new SecretKeySpec(secret, "HmacSHA256");
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtSecretKey, Clock clock) {
        var decoder = NimbusJwtDecoder.withSecretKey(jwtSecretKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        decoder.setJwtValidator(jwt -> {
            Instant now = clock.instant();
            Instant issuedAt = jwt.getIssuedAt();
            Instant expiresAt = jwt.getExpiresAt();
            Instant notBefore = jwt.getNotBefore();
            // Токен недействителен уже в момент exp, без дополнительного запаса времени.
            if (issuedAt == null
                    || expiresAt == null
                    || issuedAt.isAfter(now)
                    || !expiresAt.isAfter(now)
                    || !expiresAt.isAfter(issuedAt)
                    || expiresAt.isAfter(issuedAt.plusSeconds(MAX_ACCEPTED_LIFETIME_SECONDS))
                    || (notBefore != null && notBefore.isAfter(now))) {
                return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
            }
            return OAuth2TokenValidatorResult.success();
        });
        return decoder;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new Argon2PasswordEncoder(16, 32, 1, 12288, 3);
    }
}
