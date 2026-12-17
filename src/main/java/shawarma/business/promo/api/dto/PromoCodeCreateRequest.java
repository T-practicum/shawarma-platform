package shawarma.business.promo.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.Instant;
import shawarma.business.promo.application.PromoManagementService.CreatePromo;
import shawarma.common.validation.PromoCodeDeserializer;
import shawarma.shared.promo.DiscountType;
import shawarma.shared.promo.PromoCode;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

public record PromoCodeCreateRequest(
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
        Long maxUses,

        @JsonProperty("once_per_user") @JsonDeserialize(using = FlagDeserializer.class)
        boolean oncePerUser) {

    public CreatePromo toCommand() {
        return new CreatePromo(code, userId, discountType, discountValue, startsAt, expiresAt, maxUses, oncePerUser);
    }

    public static class FlagDeserializer extends ValueDeserializer<Boolean> {
        @Override
        public Boolean deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.currentToken().isBoolean()) {
                return context.reportInputMismatch(Boolean.class, "Ожидается логическое значение JSON");
            }
            return parser.getBooleanValue();
        }

        @Override
        public Boolean getAbsentValue(DeserializationContext context) {
            return false;
        }

        @Override
        public Boolean getNullValue(DeserializationContext context) {
            return context.reportInputMismatch(Boolean.class, "Ожидается логическое значение JSON");
        }
    }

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
