package shawarma.customer.favorite.application;

import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.customer.favorite.domain.FavoritePlace;
import shawarma.customer.favorite.persistence.FavoriteRepository;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ROLE_CUSTOMER')")
public class FavoriteService {

    private static final String FOREIGN_KEY_VIOLATION = "23503";

    private final FavoriteRepository favorites;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<FavoritePlace> list(long userId) {
        return favorites.findByUserId(userId);
    }

    @Transactional
    public void add(long userId, long placeId) {
        try {
            favorites.insert(userId, placeId, clock.instant());
        } catch (DataIntegrityViolationException exception) {
            if (exception.getMostSpecificCause() instanceof SQLException sql
                    && FOREIGN_KEY_VIOLATION.equals(sql.getSQLState())) {
                throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Точка или клиент не найдены", exception);
            }
            throw exception;
        }
    }

    @Transactional
    public void remove(long userId, long placeId) {
        favorites.delete(userId, placeId);
    }
}
