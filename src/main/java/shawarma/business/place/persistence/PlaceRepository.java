package shawarma.business.place.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Читает точки с блокировкой: команды ждут занятую строку, фоновый пересчёт пропускает её до следующего прохода. */
public interface PlaceRepository extends Repository<PlaceEntity, Long> {

    PlaceEntity save(PlaceEntity place);

    @EntityGraph(attributePaths = "photo")
    Optional<PlaceEntity> findById(Long id);

    @EntityGraph(attributePaths = "photo")
    List<PlaceEntity> findAllByOrderByIdAsc();

    boolean existsById(Long id);

    @Query(value = "SELECT * FROM places WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<PlaceEntity> findByIdForUpdate(long id);

    @Query(value = "SELECT * FROM places WHERE id = :id FOR UPDATE SKIP LOCKED", nativeQuery = true)
    Optional<PlaceEntity> findByIdForUpdateSkipLocked(long id);

    @Query("SELECT p.id FROM BusinessPlace p ORDER BY p.id")
    List<Long> findAllIds();
}
