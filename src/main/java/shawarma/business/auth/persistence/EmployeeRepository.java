package shawarma.business.auth.persistence;

import java.util.Optional;
import org.springframework.data.repository.Repository;

public interface EmployeeRepository extends Repository<EmployeeEntity, Long> {

	Optional<EmployeeEntity> findByUsername(String username);
}
