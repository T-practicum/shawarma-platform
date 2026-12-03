package shawarma.common.validation;

import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

public final class TextValidation {

    private TextValidation() {}

    public static void validateUnicode(String value) {
        if (value != null
                && value.codePoints()
                        .anyMatch(codePoint ->
                                codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректные данные запроса");
        }
    }

    public static void validateDatabaseText(String value) {
        validateUnicode(value);
        // PostgreSQL не принимает нулевой символ в текстовых полях.
        if (value != null && value.indexOf('\0') >= 0) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректные данные запроса");
        }
    }
}
