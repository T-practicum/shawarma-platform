package shawarma.business.place.persistence;

import java.util.Optional;
import org.springframework.data.repository.Repository;

public interface PlaceRepository extends Repository<PlaceEntity, Long> {

	Optional<PlaceEntity> findById(Long id);
}
