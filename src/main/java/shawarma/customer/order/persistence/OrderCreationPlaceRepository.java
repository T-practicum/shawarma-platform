package shawarma.customer.order.persistence;

import java.time.LocalTime;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class OrderCreationPlaceRepository {

    private final JdbcClient jdbc;

    public Optional<PlaceRow> find(long placeId, boolean lock) {
        return jdbc.sql("""
                SELECT status, opening_time, closing_time
                FROM places
                WHERE id = :placeId
                """ + (lock ? "FOR SHARE" : ""))
                .param("placeId", placeId)
                .query((result, rowNumber) -> new PlaceRow(
                        result.getString("status"),
                        result.getObject("opening_time", LocalTime.class),
                        result.getObject("closing_time", LocalTime.class)))
                .optional();
    }

    public record PlaceRow(
            String status,
            LocalTime openingTime,
            LocalTime closingTime) {
    }
}
