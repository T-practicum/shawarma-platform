package shawarma.business.place.application;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.place.persistence.PlaceRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PlaceQueryService {
    private final PlaceRepository places;

    public List<PlaceView> list() {
        return places.findAllByOrderByIdAsc().stream().map(PlaceView::from).toList();
    }

    public PlaceView get(long id) {
        return places.findById(id).map(PlaceView::from).orElseThrow(PlaceQueryService::notFound);
    }

    public void requireExists(long id) {
        if (!places.existsById(id)) {
            throw notFound();
        }
    }

    private static ApiException notFound() {
        return new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Точка не найдена");
    }
}
