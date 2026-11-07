package shawarma.business.menu.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface ModifierRepository extends Repository<ModifierEntity, Long> {

	@Query("""
			select modifier from BusinessModifier modifier
			join BusinessMenuItem item on item.id = modifier.menuItemId
			where item.placeId = :placeId and item.id in :menuItemIds
			order by modifier.menuItemId, modifier.id
			""")
	List<ModifierEntity> findAllByPlaceIdAndMenuItemIds(
			@Param("placeId") Long placeId, @Param("menuItemIds") List<Long> menuItemIds);
}
