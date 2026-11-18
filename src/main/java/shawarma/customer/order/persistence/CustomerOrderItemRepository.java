package shawarma.customer.order.persistence;

import org.springframework.data.repository.Repository;

import java.util.List;

public interface CustomerOrderItemRepository
        extends Repository<CustomerOrderItemEntity, Long> {

    List<CustomerOrderItemEntity> findByOrderIdOrderByIdAsc(
            Long orderId
    );

    List<CustomerOrderItemEntity> findByOrderIdInOrderByOrderIdAscIdAsc(
            List<Long> orderIds
    );
}
