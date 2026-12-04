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
            throw invalidText();
        }
    }

    public static void validateDatabaseText(String value) {
        validateUnicode(value);
        // PostgreSQL не принимает нулевой символ в текстовых полях.
        if (value != null && value.indexOf('\0') >= 0) {
            throw invalidText();
        }
    }

    public static void validateDatabaseText(String value, int maxLength) {
        validateDatabaseText(value);
        validateLength(value, maxLength);
    }

    public static void validateNonBlankDatabaseText(String value, int maxLength) {
        validateDatabaseText(value, maxLength);
        if (value.isBlank()) {
            throw invalidText();
        }
    }

    public static void validateLength(String value, int maxLength) {
        if (value == null || value.isEmpty() || value.codePointCount(0, value.length()) > maxLength) {
            throw invalidText();
        }
    }

    private static ApiException invalidText() {
        return new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректные данные запроса");
    }
}
