package shawarma.common.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.MACSigner;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.SecretKey;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jwt.JwtEncodingException;
import org.springframework.stereotype.Component;

/** Выпускает JWT на 15 минут, добавляя к данным контура время выдачи и срок действия. */
@Component
@RequiredArgsConstructor
public class JwtTokenIssuer {

    public static final int LIFETIME_SECONDS = 900;

    private final SecretKey jwtSecretKey;
    private final Clock clock;

    public String issue(String subject, Map<String, Object> claims) {
        long now = clock.instant().getEpochSecond();
        var payload = new HashMap<>(claims);
        payload.put("sub", subject);
        payload.put("iat", now);
        payload.put("exp", now + LIFETIME_SECONDS);
        payload.put("jti", UUID.randomUUID().toString());
        // NimbusJwtEncoder удаляет пробельный sub, разрешённый контрактом сотрудника.
        var header = new JWSHeader.Builder(JWSAlgorithm.HS256)
                .type(JOSEObjectType.JWT)
                .build();
        var jwt = new JWSObject(header, new Payload(payload));
        try {
            jwt.sign(new MACSigner(jwtSecretKey));
            return jwt.serialize();
        } catch (JOSEException exception) {
            throw new JwtEncodingException("Не удалось выпустить JWT", exception);
        }
    }
}
