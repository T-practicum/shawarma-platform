package shawarma.common.security;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.MACSigner;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

class JwtConfigurationTest {

    private static final Instant NOW = Instant.parse("2026-11-07T12:00:00Z");
    private final SecretKey key =
            new SecretKeySpec("0123456789abcdef".repeat(4).getBytes(StandardCharsets.US_ASCII), "HmacSHA256");
    private final JwtDecoder decoder = new JwtConfiguration().jwtDecoder(key, Clock.fixed(NOW, ZoneOffset.UTC));

    @ParameterizedTest
    @ValueSource(strings = {"cook", " ", "🙂", "+79000000001"})
    void issuedTokensKeepSubjectClaimsAndFifteenMinuteLifetime(String subject) {
        var clock = Clock.fixed(NOW.plusNanos(123456000), ZoneOffset.UTC);
        var issuer = new JwtTokenIssuer(key, clock);
        var claims = Map.<String, Object>of("role", "COOK", "employee_id", 1L, "place_id", 2L, "full_name", " ");
        var jwt = decoder.decode(issuer.issue(subject, claims));
        assertThat(jwt.getSubject()).isEqualTo(subject);
        assertThat(jwt.getIssuedAt()).isEqualTo(NOW);
        assertThat(jwt.getExpiresAt()).isEqualTo(NOW.plusSeconds(900));
        assertThat(jwt.getHeaders()).containsEntry("alg", "HS256").containsEntry("typ", "JWT");
        assertThat(jwt.getClaims()).containsAllEntriesOf(claims);
        assertThat(decoder.decode(issuer.issue(subject, claims)).getId()).isNotEqualTo(jwt.getId());
    }

    @Test
    void passwordsUseArgon2idWithExplicitParametersAndRandomSalt() {
        var encoder = new JwtConfiguration().passwordEncoder();
        String hash = requireNonNull(encoder.encode("shawarma-dev"));
        assertThat(hash).startsWith("$argon2id$v=19$m=12288,t=3,p=1$");
        String[] parts = hash.split("\\$");
        assertThat(java.util.Base64.getDecoder().decode(parts[4])).hasSize(16);
        assertThat(java.util.Base64.getDecoder().decode(parts[5])).hasSize(32);
        assertThat(encoder.matches("shawarma-dev", hash)).isTrue();
        assertThat(encoder.matches("wrong", hash)).isFalse();
        assertThat(encoder.encode("shawarma-dev")).isNotEqualTo(hash);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not-base64!", "c2hvcnQ="})
    void missingMalformedAndShortKeysPreventStartup(String secret) {
        assertThatThrownBy(() -> new JwtConfiguration().jwtSecretKey(secret))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JWT_SECRET");
    }

    @Test
    void signatureAlgorithmAndExactExpiryAreChecked() throws Exception {
        var claims = claims();
        claims.put("iat", NOW.minusSeconds(3599).getEpochSecond());
        claims.put("exp", NOW.plusSeconds(1).getEpochSecond());
        assertThat(decoder.decode(sign(claims)).getExpiresAt()).isEqualTo(NOW.plusSeconds(1));
        claims.put("exp", NOW.getEpochSecond());
        assertThatThrownBy(() -> decoder.decode(sign(claims))).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoder.decode(sign(claims(), JWSAlgorithm.HS256, new byte[32])))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoder.decode(sign(claims(), JWSAlgorithm.HS512, key.getEncoded())))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void missingAndInvalidTimestampsAreRejected() {
        var invalid = Map.of(
                "iat",
                NOW.plusSeconds(1).getEpochSecond(),
                "nbf",
                NOW.plusSeconds(1).getEpochSecond(),
                "exp",
                NOW.plusSeconds(3601).getEpochSecond());
        for (var entry : invalid.entrySet()) {
            var claims = claims();
            claims.put(entry.getKey(), entry.getValue());
            assertThatThrownBy(() -> decoder.decode(sign(claims)))
                    .as(entry.getKey())
                    .isInstanceOf(JwtException.class);
        }
        for (String missing : List.of("iat", "exp")) {
            var claims = claims();
            claims.remove(missing);
            assertThatThrownBy(() -> decoder.decode(sign(claims))).as(missing).isInstanceOf(JwtException.class);
        }
    }

    private Map<String, Object> claims() {
        return new HashMap<>(Map.of(
                "sub",
                "cook",
                "iat",
                NOW.getEpochSecond(),
                "exp",
                NOW.plusSeconds(3600).getEpochSecond()));
    }

    private String sign(Map<String, Object> claims) throws Exception {
        return sign(claims, JWSAlgorithm.HS256, key.getEncoded());
    }

    private String sign(Map<String, Object> claims, JWSAlgorithm algorithm, byte[] key) throws Exception {
        var jwt = new JWSObject(new JWSHeader(algorithm), new Payload(claims));
        jwt.sign(new MACSigner(key));
        return jwt.serialize();
    }
}
