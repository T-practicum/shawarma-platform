package shawarma.shared.promo;

import java.util.Locale;
import java.util.regex.Pattern;

public record PromoCode(String value) {

    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{3,32}");

    public PromoCode {
        if (value == null) {
            throw new IllegalArgumentException("Укажите промокод");
        }
        String stripped = value.strip();
        if (!FORMAT.matcher(stripped).matches()) {
            throw new IllegalArgumentException(
                    "Промокод должен содержать от 3 до 32 латинских букв, цифр, дефисов или подчёркиваний");
        }
        value = stripped.toUpperCase(Locale.ROOT);
    }
}
