package shawarma.common.security;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.stereotype.Component;

/** Выпускает JWT на час, добавляя к данным контура время выдачи и срок действия. */
@Component
@RequiredArgsConstructor
public class JwtTokenIssuer {

	public static final int LIFETIME_SECONDS = 3600;

	private final JwtEncoder encoder;
	private final Clock clock;

	public String issue(String subject, Map<String, Object> claims) {
		var now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
		var payload = JwtClaimsSet.builder()
				.claims(values -> values.putAll(claims))
				.subject(subject)
				.issuedAt(now)
				.expiresAt(now.plusSeconds(LIFETIME_SECONDS))
				.build();
		var header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
		return encoder.encode(JwtEncoderParameters.from(header, payload)).getTokenValue();
	}
}
