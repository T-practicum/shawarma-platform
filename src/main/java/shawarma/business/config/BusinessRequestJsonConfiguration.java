package shawarma.business.config;

import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import shawarma.business.admin.api.dto.ManagerCreateRequest;
import shawarma.business.admin.api.dto.PlaceCreateRequest;
import shawarma.business.menu.api.dto.MenuItemCreateRequest;
import shawarma.business.menu.api.dto.MenuItemUpdateRequest;
import shawarma.business.menu.api.dto.ModifierCreateRequest;
import shawarma.business.menu.api.dto.ModifierUpdateRequest;
import shawarma.business.place.api.dto.PlaceCoordinatesUpdateRequest;
import shawarma.business.place.api.dto.PlacePauseRequest;
import shawarma.shared.menu.MenuCategory;
import shawarma.shared.menu.ModifierType;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.MutableCoercionConfig;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.LogicalType;

@Configuration(proxyBeanMethods = false)
public class BusinessRequestJsonConfiguration implements WebMvcConfigurer {

    private static final MediaType JSON_SUFFIX = new MediaType("application", "*+json");

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.configureMessageConverters(converter -> {
            if (converter instanceof JacksonJsonHttpMessageConverter json) {
                configureRequestMapper(json);
            }
        });
    }

    private static void configureRequestMapper(JacksonJsonHttpMessageConverter converter) {
        var enumReaders = new SimpleModule()
                .addDeserializer(MenuCategory.class, new ExactEnumDeserializer<>(MenuCategory.class))
                .addDeserializer(ModifierType.class, new ExactEnumDeserializer<>(ModifierType.class));
        var strict = converter
                .getMapper()
                .rebuild()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .withCoercionConfig(
                        LogicalType.Textual,
                        config -> reject(
                                config,
                                CoercionInputShape.Integer,
                                CoercionInputShape.Float,
                                CoercionInputShape.Boolean))
                .withCoercionConfig(
                        LogicalType.Integer,
                        config -> reject(
                                config,
                                CoercionInputShape.String,
                                CoercionInputShape.EmptyString,
                                CoercionInputShape.Float,
                                CoercionInputShape.Boolean))
                .withCoercionConfig(
                        LogicalType.Float,
                        config -> reject(
                                config,
                                CoercionInputShape.String,
                                CoercionInputShape.EmptyString,
                                CoercionInputShape.Boolean))
                .withCoercionConfig(
                        LogicalType.Boolean,
                        config -> reject(
                                config,
                                CoercionInputShape.String,
                                CoercionInputShape.EmptyString,
                                CoercionInputShape.Integer,
                                CoercionInputShape.Float))
                .addModule(enumReaders)
                .build();

        for (var type : List.of(
                ManagerCreateRequest.class,
                MenuItemCreateRequest.class,
                MenuItemUpdateRequest.class,
                ModifierCreateRequest.class,
                ModifierUpdateRequest.class,
                PlaceCreateRequest.class,
                PlaceCoordinatesUpdateRequest.class,
                PlacePauseRequest.class)) {
            converter.registerMappersForType(type, mappers -> {
                mappers.put(MediaType.APPLICATION_JSON, strict);
                mappers.put(JSON_SUFFIX, strict);
            });
        }
    }

    private static void reject(MutableCoercionConfig config, CoercionInputShape... shapes) {
        for (var shape : shapes) {
            config.setCoercion(shape, CoercionAction.Fail);
        }
    }

    /** Сохраняет точное совпадение имени enum, включая пробелы и регистр. */
    private static final class ExactEnumDeserializer<E extends Enum<E>> extends ValueDeserializer<E> {
        private final Class<E> type;

        private ExactEnumDeserializer(Class<E> type) {
            this.type = type;
        }

        @Override
        public E deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(type, "Ожидается строковое значение %s", type.getSimpleName());
            }
            String text = parser.getString();
            try {
                return Enum.valueOf(type, text);
            } catch (IllegalArgumentException exception) {
                return context.reportInputMismatch(type, "Недопустимое значение %s", type.getSimpleName());
            }
        }
    }
}
