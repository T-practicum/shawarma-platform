package shawarma.common.security;

import jakarta.servlet.DispatcherType;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import shawarma.shared.media.PhotoView;

/** проверка JWT и доступ к маршрутам */
@Configuration(proxyBeanMethods = false)
// включает @PreAuthorize в сервисах
@EnableMethodSecurity
public class SecurityConfiguration {

    private static final String MANAGER_ROLE = "MANAGER";
    private static final String CUSTOMER_AUTHORITY = "ROLE_CUSTOMER";

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http, SecurityErrorHandler errors, List<JwtPrincipalConverter> converters) throws Exception {

        return http
                // входим по JWT, без форм и Basic Auth
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                // не запоминаем пользователя в сессии
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                // общий формат ошибок 401 и 403
                .exceptionHandling(
                        handler -> handler.authenticationEntryPoint(errors).accessDeniedHandler(errors))
                // проверяем JWT и получаем пользователя с его ролью
                .oauth2ResourceServer(server -> server.authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors)
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(new JwtAuthenticationConverter(converters))))

                // роли проверяем здесь и в @PreAuthorize сервисов - при изменениях обновляем оба места
                // новые маршруты добавляем сюда; срабатывает первое подходящее правило
                .authorizeHttpRequests(access -> access
                        // не мешаем обработке ошибок
                        .dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()

                        // доступно без входа
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/business/auth/login",
                                "/api/v1/business/auth/refresh",
                                "/api/v1/business/auth/logout",
                                "/api/v1/auth/login",
                                "/api/v1/auth/refresh",
                                "/api/v1/auth/logout",
                                "/api/v1/auth/register")
                        .permitAll()
                        .requestMatchers(
                                HttpMethod.GET,
                                "/swagger-ui.html",
                                "/swagger-ui/**",
                                "/v3/api-docs",
                                "/v3/api-docs/**",
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness",
                                "/actuator/prometheus",
                                "/api/v1/business/places",
                                "/api/v1/business/places/{placeId}",
                                "/api/v1/places/{placeId}/menu",
                                PhotoView.PATH + "/{id}")
                        .permitAll()

                        // профиль, кухня и стоп-лист - повар или менеджер
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/business/auth/me",
                                "/api/v1/kitchen/orders",
                                "/api/v1/kitchen/orders/{orderId}",
                                "/api/v1/business/places/{placeId}/stop-list")
                        .hasAnyRole("COOK", MANAGER_ROLE)
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/kitchen/orders/{orderId}/status")
                        .hasAnyRole("COOK", MANAGER_ROLE)
                        .requestMatchers(HttpMethod.POST, "/api/v1/business/places/{placeId}/stop-list")
                        .hasAnyRole("COOK", MANAGER_ROLE)

                        // управление точкой, меню и персоналом - только менеджер
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/business/places/{placeId}/employees",
                                "/api/v1/business/places/{placeId}/promo-codes",
                                "/api/v1/business/places/{placeId}/pause",
                                "/api/v1/business/places/{placeId}/resume",
                                "/api/v1/business/places/{placeId}/menu",
                                "/api/v1/business/places/{placeId}/menu/{itemId}/modifiers")
                        .hasRole(MANAGER_ROLE)
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/business/places/{placeId}/status",
                                "/api/v1/business/places/{placeId}/employees",
                                "/api/v1/business/places/{placeId}/promo-codes",
                                "/api/v1/business/places/{placeId}/reviews",
                                "/api/v1/business/places/{placeId}/menu")
                        .hasRole(MANAGER_ROLE)
                        .requestMatchers(
                                HttpMethod.PATCH,
                                "/api/v1/business/places/{placeId}/schedule",
                                "/api/v1/business/places/{placeId}/coordinates",
                                "/api/v1/business/places/{placeId}/employees/{employeeId}",
                                "/api/v1/business/places/{placeId}/menu/{itemId}",
                                "/api/v1/business/places/{placeId}/menu/{itemId}/modifiers/{modifierId}")
                        .hasRole(MANAGER_ROLE)
                        .requestMatchers(
                                HttpMethod.DELETE,
                                "/api/v1/business/places/{placeId}/promo-codes/{promoId}",
                                "/api/v1/business/places/{placeId}/photo",
                                "/api/v1/business/places/{placeId}/menu/{itemId}/photo",
                                "/api/v1/business/places/{placeId}/menu/{itemId}/modifiers/{modifierId}")
                        .hasRole(MANAGER_ROLE)
                        .requestMatchers(
                                HttpMethod.PUT,
                                "/api/v1/business/places/{placeId}/photo",
                                "/api/v1/business/places/{placeId}/menu/{itemId}/photo")
                        .hasRole(MANAGER_ROLE)

                        // корзина, заказы, отзывы и избранное - покупатель
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/auth/me",
                                "/api/v1/cart",
                                "/api/v1/favorites",
                                "/api/v1/places/{placeId}/reviews",
                                "/api/v1/orders/active",
                                "/api/v1/orders/completed",
                                "/api/v1/orders/latest",
                                "/api/v1/orders/{orderId}")
                        .hasAuthority(CUSTOMER_AUTHORITY)
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/cart/items",
                                "/api/v1/cart/promo-code/preview",
                                "/api/v1/orders",
                                "/api/v1/orders/{orderId}/review")
                        .hasAuthority(CUSTOMER_AUTHORITY)
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/cart/items/{itemId}")
                        .hasAuthority(CUSTOMER_AUTHORITY)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/favorites/{placeId}")
                        .hasAuthority(CUSTOMER_AUTHORITY)
                        .requestMatchers(
                                HttpMethod.DELETE,
                                "/api/v1/cart",
                                "/api/v1/cart/items/{itemId}",
                                "/api/v1/favorites/{placeId}")
                        .hasAuthority(CUSTOMER_AUTHORITY)

                        // всё остальное запрещено
                        .anyRequest()
                        .denyAll())
                .build();
    }
}
