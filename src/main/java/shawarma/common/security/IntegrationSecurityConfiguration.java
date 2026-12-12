package shawarma.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
public class IntegrationSecurityConfiguration {

    public static final String ISSUER_ATTRIBUTE = "shawarma.integration.issuer";
    private static final String AUTH_PATH = "/internal/v1/external-auth";

    @Bean
    @Order(2)
    SecurityFilterChain integrationSecurityFilterChain(
            HttpSecurity http,
            SecurityErrorHandler errors,
            List<JwtPrincipalConverter> converters,
            @Value("${INTEGRATION_IDENTITY_ISSUER:}") String issuer,
            @Value("${INTEGRATION_IDENTITY_TOKEN:}") String identityToken,
            @Value("${INTEGRATION_ORDER_EVENTS_TOKEN:}") String eventsToken)
            throws Exception {
        if ((!identityToken.isBlank() && (issuer.isBlank() || issuer.length() > 128))
                || (!identityToken.isBlank() && identityToken.equals(eventsToken))) {
            throw new IllegalArgumentException("Для интеграции требуются корректный issuer и раздельные секреты");
        }

        var paths = PathPatternRequestMatcher.withDefaults();
        var link = paths.matcher(HttpMethod.POST, AUTH_PATH + "/link");
        var events = new OrRequestMatcher(
                paths.matcher(HttpMethod.GET, "/internal/v1/order-events"),
                paths.matcher(HttpMethod.POST, "/internal/v1/order-statuses"));
        var bearer = new DefaultBearerTokenResolver();
        return http.securityMatcher("/internal/v1", "/internal/v1/**")
                .csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(
                        handler -> handler.authenticationEntryPoint(errors).accessDeniedHandler(errors))
                .oauth2ResourceServer(server -> server.bearerTokenResolver(
                                request -> link.matches(request) ? bearer.resolve(request) : null)
                        .authenticationEntryPoint(errors)
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(new JwtAuthenticationConverter(converters))))
                .addFilterBefore(
                        new IntegrationTokenFilter(errors, events, issuer, identityToken, eventsToken),
                        BearerTokenAuthenticationFilter.class)
                .authorizeHttpRequests(access -> access.requestMatchers(link)
                        .hasAuthority("ROLE_CUSTOMER")
                        .requestMatchers(
                                events,
                                paths.matcher(HttpMethod.POST, AUTH_PATH + "/owner"),
                                paths.matcher(HttpMethod.POST, AUTH_PATH + "/session"),
                                paths.matcher(HttpMethod.POST, AUTH_PATH + "/register"))
                        .permitAll()
                        .anyRequest()
                        .denyAll())
                .build();
    }

    private static final class IntegrationTokenFilter extends OncePerRequestFilter {

        private final SecurityErrorHandler errors;
        private final RequestMatcher events;
        private final String issuer;
        private final byte[] identityToken;
        private final byte[] eventsToken;

        private IntegrationTokenFilter(
                SecurityErrorHandler errors,
                RequestMatcher events,
                String issuer,
                String identityToken,
                String eventsToken) {
            this.errors = errors;
            this.events = events;
            this.issuer = issuer;
            this.identityToken = secretBytes(identityToken);
            this.eventsToken = secretBytes(eventsToken);
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            var headers = request.getHeaders("X-Integration-Token");
            byte[] token = headers.hasMoreElements() ? secretBytes(headers.nextElement()) : new byte[0];
            boolean identity = token.length > 0 && MessageDigest.isEqual(identityToken, token);
            boolean reader = token.length > 0 && MessageDigest.isEqual(eventsToken, token);
            if (headers.hasMoreElements() || (!identity && !reader)) {
                errors.commenceIntegration(request, response);
                return;
            }
            if (events.matches(request) ? !reader : !identity) {
                errors.handle(request, response, new AccessDeniedException("Недостаточно прав интеграции"));
                return;
            }
            if (identity) {
                request.setAttribute(ISSUER_ATTRIBUTE, issuer);
            }
            chain.doFilter(request, response);
        }

        private static byte[] secretBytes(String secret) {
            return secret.isBlank() ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        }
    }
}
