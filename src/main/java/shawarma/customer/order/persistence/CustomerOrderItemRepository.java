package shawarma.customer.order.persistence;

import java.util.List;
import org.springframework.data.repository.Repository;

public interface CustomerOrderItemRepository extends Repository<CustomerOrderItemEntity, Long> {

    List<CustomerOrderItemEntity> findByOrderIdOrderByIdAsc(Long orderId);

    List<CustomerOrderItemEntity> findByOrderIdInOrderByOrderIdAscIdAsc(List<Long> orderIds);
}
