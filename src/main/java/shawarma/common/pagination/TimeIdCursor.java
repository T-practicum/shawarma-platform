package shawarma.common.pagination;

import java.time.DateTimeException;
import java.time.OffsetDateTime;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

/** Курсор сортировки по времени и идентификатору. */
public record TimeIdCursor(OffsetDateTime createdAt, long id) {

    public static TimeIdCursor parse(String cursor, String errorMessage) {
        if (cursor == null) {
            return new TimeIdCursor(null, 0);
        }
        int separator = cursor.indexOf('/');
        if (separator < 0) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, errorMessage);
        }
        try {
            var time = OffsetDateTime.parse(cursor.substring(0, separator));
            long id = Long.parseLong(cursor, separator + 1, cursor.length(), 10);
            if (id > 0 && time.getYear() >= 1 && time.getYear() <= 9999) {
                return new TimeIdCursor(time, id);
            }
        } catch (DateTimeException | NumberFormatException exception) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, errorMessage, exception);
        }
        throw new ApiException(ErrorCode.VALIDATION_ERROR, errorMessage);
    }
}
