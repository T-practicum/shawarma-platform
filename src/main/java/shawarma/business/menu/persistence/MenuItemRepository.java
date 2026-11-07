package shawarma.business.menu.persistence;

import java.util.List;
import org.springframework.data.repository.Repository;

public interface MenuItemRepository extends Repository<MenuItemEntity, Long> {

	List<MenuItemEntity> findAllByPlaceIdOrderByIdAsc(Long placeId);
}
