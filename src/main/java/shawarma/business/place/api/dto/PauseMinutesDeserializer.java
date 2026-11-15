package shawarma.business.place.api.dto;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/** Длительность паузы принимается только целым JSON-числом, без преобразования дробей и строк. */
public class PauseMinutesDeserializer extends ValueDeserializer<Integer> {

	@Override
	public Integer deserialize(JsonParser parser, DeserializationContext context) {
		if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
			return context.reportInputMismatch(Integer.class, "pause_minutes должен быть целым JSON-числом");
		}
		return parser.getIntValue();
	}
}
