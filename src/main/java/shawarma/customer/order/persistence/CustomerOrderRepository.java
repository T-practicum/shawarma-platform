package shawarma.customer.order.persistence;

import org.springframework.data.repository.Repository;
import shawarma.shared.order.OrderStatus;

import java.util.List;
import java.util.Optional;

public interface CustomerOrderRepository extends Repository<CustomerOrderEntity, Long> {

    List<CustomerOrderEntity>
    findByUserIdAndStatusInOrderByCreatedAtDescIdDesc(
            Long userId,
            List<OrderStatus> statuses
    );

    Optional<CustomerOrderEntity>
    findFirstByUserIdOrderByCreatedAtDescIdDesc(
            Long userId
    );

    Optional<CustomerOrderEntity> findByIdAndUserId(
            Long id,
            Long userId
    );
}
