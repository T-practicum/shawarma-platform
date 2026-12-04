package shawarma.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
public class AdminSecurityConfiguration {

    private static final String HEADER = "X-Admin-Password";
    private static final String AUTHORITY = "ROLE_PLATFORM_ADMIN";
    private static final String PROMO_CODES = "/api/v1/admin/promo-codes";
    public static final String REQUIRE_ADMIN = "hasAuthority('" + AUTHORITY + "')";

    @Bean
    @Order(1)
    SecurityFilterChain adminSecurityFilterChain(
            HttpSecurity http, SecurityErrorHandler errors, @Value("${security.admin.password}") String password)
            throws Exception {
        return http.securityMatcher("/api/v1/admin/**")
                .csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(handler ->
                        handler.authenticationEntryPoint(errors::commenceAdmin).accessDeniedHandler(errors))
                .addFilterBefore(new AdminPasswordFilter(password), AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(access -> access.requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/admin/places",
                                "/api/v1/admin/places/{placeId}/managers",
                                PROMO_CODES)
                        .hasAuthority(AUTHORITY)
                        .requestMatchers(HttpMethod.GET, PROMO_CODES)
                        .hasAuthority(AUTHORITY)
                        .requestMatchers(HttpMethod.DELETE, PROMO_CODES + "/{promoId}")
                        .hasAuthority(AUTHORITY)
                        .anyRequest()
                        .denyAll())
                .build();
    }

    private static final class AdminPasswordFilter extends OncePerRequestFilter {
        private final byte[] expected;

        AdminPasswordFilter(String password) {
            expected = password.isBlank() ? new byte[0] : password.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (matches(request)) {
                var context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(new PreAuthenticatedAuthenticationToken(
                        "platform-admin", null, AuthorityUtils.createAuthorityList(AUTHORITY)));
                SecurityContextHolder.setContext(context);
            }
            chain.doFilter(request, response);
        }

        private boolean matches(HttpServletRequest request) {
            var headers = request.getHeaders(HEADER);
            if (expected.length == 0 || !headers.hasMoreElements()) {
                return false;
            }
            String provided = headers.nextElement();
            return !headers.hasMoreElements()
                    && MessageDigest.isEqual(expected, provided.getBytes(StandardCharsets.UTF_8));
        }
    }
}
