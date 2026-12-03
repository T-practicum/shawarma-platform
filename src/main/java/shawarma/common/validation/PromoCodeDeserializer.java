package shawarma.common.validation;

import shawarma.shared.promo.PromoCode;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

public class PromoCodeDeserializer extends ValueDeserializer<PromoCode> {
    @Override
    public PromoCode deserialize(JsonParser parser, DeserializationContext context) {
        if (parser.currentToken() != JsonToken.VALUE_STRING) {
            return context.reportInputMismatch(PromoCode.class, "Промокод должен быть строкой JSON");
        }
        try {
            return new PromoCode(parser.getString());
        } catch (IllegalArgumentException exception) {
            return context.reportInputMismatch(PromoCode.class, exception.getMessage());
        }
    }
}
