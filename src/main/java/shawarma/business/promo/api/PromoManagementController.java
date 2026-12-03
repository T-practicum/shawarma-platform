package shawarma.business.promo.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.promo.api.dto.PlacePromoCodesResponse;
import shawarma.business.promo.application.PromoManagementService;
import shawarma.common.validation.PromoCodeDeserializer;
import shawarma.shared.promo.DiscountType;
import shawarma.shared.promo.PromoCode;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/business/places/{placeId}/promo-codes")
public class PromoManagementController {

    private final PromoManagementService promos;

    @GetMapping
    public PlacePromoCodesResponse listPlacePromoCodes(
            @PathVariable long placeId,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) String cursor) {
        return PlacePromoCodesResponse.from(promos.list(placeId, limit, cursor));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreateResponse create(@PathVariable long placeId, @Valid @RequestBody CreateRequest request) {
        var created = promos.create(
                placeId,
                request.code(),
                request.userId(),
                request.discountType(),
                request.discountValue(),
                request.startsAt(),
                request.expiresAt(),
                request.maxUses());
        return new CreateResponse(created.id(), created.code());
    }

    @DeleteMapping("/{promoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(@PathVariable long placeId, @PathVariable long promoId) {
        promos.disable(placeId, promoId);
    }

    public record CreateResponse(
            @JsonProperty("promo_code_id") long promoCodeId, String code) {}

    public record CreateRequest(
            @NotNull @JsonDeserialize(using = PromoCodeDeserializer.class)
            PromoCode code,

            @JsonProperty("user_id") @Positive @JsonDeserialize(using = IntegerDeserializer.class)
            Long userId,

            @JsonProperty("discount_type") @NotNull @JsonDeserialize(using = DiscountTypeDeserializer.class)
            DiscountType discountType,

            @JsonProperty("discount_value")
            @NotNull
            @Digits(integer = 8, fraction = 2)
            @DecimalMin("0.01")
            @JsonDeserialize(using = DecimalDeserializer.class)
            BigDecimal discountValue,

            @JsonProperty("starts_at") @JsonDeserialize(using = TimestampDeserializer.class)
            Instant startsAt,

            @JsonProperty("expires_at") @JsonDeserialize(using = TimestampDeserializer.class)
            Instant expiresAt,

            @JsonProperty("max_uses") @Positive @JsonDeserialize(using = IntegerDeserializer.class)
            Long maxUses) {}

    public static class IntegerDeserializer extends ValueDeserializer<Long> {
        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
                return context.reportInputMismatch(Long.class, "Ожидается целое число JSON");
            }
            return parser.getLongValue();
        }
    }

    public static class DecimalDeserializer extends ValueDeserializer<BigDecimal> {
        @Override
        public BigDecimal deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.currentToken().isNumeric()) {
                return context.reportInputMismatch(BigDecimal.class, "Ожидается число JSON");
            }
            return parser.getDecimalValue();
        }
    }

    public static class DiscountTypeDeserializer extends ValueDeserializer<DiscountType> {
        @Override
        public DiscountType deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.currentToken() == JsonToken.VALUE_STRING) {
                try {
                    return DiscountType.valueOf(parser.getString());
                } catch (IllegalArgumentException ignored) {
                    // Неизвестное значение обрабатывается так же, как неверный тип.
                }
            }
            return context.reportInputMismatch(DiscountType.class, "Тип скидки должен быть FIXED или PERCENT");
        }
    }

    public static class TimestampDeserializer extends ValueDeserializer<Instant> {
        @Override
        public Instant deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.currentToken() == JsonToken.VALUE_STRING) {
                try {
                    var value = java.time.OffsetDateTime.parse(parser.getString());
                    if (value.getYear() >= 1 && value.getYear() <= 9999) {
                        return value.toInstant();
                    }
                } catch (java.time.format.DateTimeParseException ignored) {
                    // Поля принимают время ISO 8601 с явно указанным смещением.
                }
            }
            return context.reportInputMismatch(Instant.class, "Ожидается дата и время со смещением");
        }
    }
}
