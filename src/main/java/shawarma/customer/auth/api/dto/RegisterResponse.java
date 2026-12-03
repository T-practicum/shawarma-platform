package shawarma.customer.auth.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

public record RegisterResponse(
        @JsonProperty("user_id") long userId,
        String name,
        String phone,
        @JsonProperty("created_at") Instant createdAt) {}
