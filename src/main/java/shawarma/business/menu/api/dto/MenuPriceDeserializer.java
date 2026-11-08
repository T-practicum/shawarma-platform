package shawarma.business.menu.api.dto;

import java.math.BigDecimal;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/** Цена принимается только JSON-числом и читается сразу в BigDecimal без округления через double. */
public class MenuPriceDeserializer extends ValueDeserializer<BigDecimal> {
	@Override
	public BigDecimal deserialize(JsonParser parser, DeserializationContext context) {
		if (!parser.currentToken().isNumeric()) {
			return context.reportInputMismatch(BigDecimal.class, "Цена должна быть JSON-числом");
		}
		return parser.getDecimalValue();
	}
}
