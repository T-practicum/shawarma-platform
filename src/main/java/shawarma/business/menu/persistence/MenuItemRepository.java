package shawarma.business.menu.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface MenuItemRepository extends Repository<MenuItemEntity, Long> {

    @EntityGraph(attributePaths = "photo")
    List<MenuItemEntity> findAllByPlaceIdOrderByIdAsc(Long placeId);

    @EntityGraph(attributePaths = "photo")
    List<MenuItemEntity> findAllByPlaceIdAndArchivedFalseOrderByIdAsc(Long placeId);

    MenuItemEntity save(MenuItemEntity item);

    @Query(
            value = "SELECT * FROM menu_items WHERE place_id = :placeId AND id IN (:ids) ORDER BY id FOR UPDATE",
            nativeQuery = true)
    List<MenuItemEntity> lockAll(long placeId, List<Long> ids);

    @Query("SELECT item.placeId FROM BusinessMenuItem item WHERE item.id = :id")
    Optional<Long> findPlaceId(long id);
}
