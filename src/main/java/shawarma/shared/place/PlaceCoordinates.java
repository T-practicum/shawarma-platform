package shawarma.shared.place;

import java.math.BigDecimal;
import java.math.RoundingMode;

public record PlaceCoordinates(BigDecimal latitude, BigDecimal longitude) {

    private static final int SCALE = 6;

    public PlaceCoordinates {
        latitude = normalize(latitude, 90);
        longitude = normalize(longitude, 180);
    }

    public static PlaceCoordinates ofNullable(BigDecimal latitude, BigDecimal longitude) {
        return latitude == null && longitude == null ? null : new PlaceCoordinates(latitude, longitude);
    }

    private static BigDecimal normalize(BigDecimal value, int limit) {
        if (value == null || value.abs().compareTo(BigDecimal.valueOf(limit)) > 0) {
            throw new IllegalArgumentException("Некорректные координаты точки");
        }
        if (value.scale() <= SCALE) {
            return value.setScale(SCALE, RoundingMode.UNNECESSARY);
        }
        var normalized = value.stripTrailingZeros();
        if (normalized.scale() > SCALE) {
            throw new IllegalArgumentException("Некорректные координаты точки");
        }
        return normalized.setScale(SCALE, RoundingMode.UNNECESSARY);
    }
}
