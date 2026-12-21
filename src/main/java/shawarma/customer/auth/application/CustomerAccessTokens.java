package shawarma.customer.auth.application;

import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.customer.auth.persistence.CustomerAccount;

@Component
@RequiredArgsConstructor
class CustomerAccessTokens {

    private final JwtTokenIssuer tokens;

    String issue(CustomerAccount customer) {
        return tokens.issue(
                Long.toString(customer.id()),
                Map.of("user_id", customer.id(), "name", customer.name(), "role", "ROLE_CUSTOMER"));
    }
}
