package shawarma.customer.auth.api.dto;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonProperty;

public record RegisterResponse(
        @JsonProperty("user_id") long userId,
        String name,
        String phone,
        @JsonProperty("created_at") Instant createdAt) {
}