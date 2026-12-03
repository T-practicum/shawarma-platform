package shawarma.business.auth.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface EmployeeRepository extends Repository<EmployeeEntity, Long> {

    Optional<EmployeeEntity> findByUsername(String username);

    Optional<EmployeeEntity> findById(long id);

    @Query(value = "SELECT * FROM employees WHERE id = :id FOR SHARE", nativeQuery = true)
    Optional<EmployeeEntity> findByIdForShare(long id);

    List<EmployeeEntity> findAllByPlaceIdOrderByIdAsc(long placeId);

    @Query(value = """
			SELECT * FROM employees
			WHERE id = :actorId OR (place_id = :placeId AND id = :employeeId)
			ORDER BY id FOR UPDATE
			""", nativeQuery = true)
    List<EmployeeEntity> lockForManagement(long actorId, long placeId, long employeeId);

    @Query("SELECT employee.placeId FROM BusinessEmployee employee WHERE employee.id = :id")
    Optional<Long> findPlaceId(long id);
}
