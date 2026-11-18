package shawarma.customer.order.persistence;

import org.springframework.data.repository.Repository;

public interface OrderCreationRepository
        extends Repository<OrderCreationEntity, Long> {

    OrderCreationEntity save(OrderCreationEntity order);
}
