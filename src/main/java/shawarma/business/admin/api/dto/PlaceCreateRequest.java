package shawarma.business.admin.api.dto;

import static shawarma.business.place.api.dto.PlaceScheduleTime.HH_MM_PATTERN;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record PlaceCreateRequest(
        @NotNull String name,
        @NotNull String address,

        @NotNull @Pattern(regexp = HH_MM_PATTERN) @JsonProperty("opening_time")
        String openingTime,

        @NotNull @Pattern(regexp = HH_MM_PATTERN) @JsonProperty("closing_time")
        String closingTime) {}
