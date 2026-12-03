package shawarma.business.menu.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface ModifierRepository extends Repository<ModifierEntity, Long> {

    ModifierEntity save(ModifierEntity modifier);

    void delete(ModifierEntity modifier);

    @Query(value = "SELECT * FROM modifiers WHERE menu_item_id = :itemId AND id = :id FOR UPDATE", nativeQuery = true)
    Optional<ModifierEntity> lock(long itemId, long id);

    @Query(value = """
			SELECT m.* FROM modifiers m JOIN menu_items i ON i.id = m.menu_item_id
			WHERE i.place_id = :placeId AND m.id IN (:ids) ORDER BY m.id FOR UPDATE OF m
			""", nativeQuery = true)
    List<ModifierEntity> lockAll(long placeId, List<Long> ids);

    // метаданные читаем без JPA-сущностей - актуальные значения загрузятся после блокировки.
    @Query("""
			SELECT m.id AS id, m.menuItemId AS menuItemId, i.placeId AS placeId
			FROM BusinessModifier m JOIN BusinessMenuItem i ON i.id = m.menuItemId WHERE m.id IN :ids
			""")
    List<Reference> findReferences(List<Long> ids);

    interface Reference {
        Long getId();

        Long getMenuItemId();

        Long getPlaceId();
    }

    @Query("""
			select modifier from BusinessModifier modifier
			join BusinessMenuItem item on item.id = modifier.menuItemId
			where item.placeId = :placeId and item.id in :menuItemIds
			order by modifier.menuItemId, modifier.id
			""")
    List<ModifierEntity> findAllByPlaceIdAndMenuItemIds(
            @Param("placeId") Long placeId, @Param("menuItemIds") List<Long> menuItemIds);
}
