package shawarma.customer.order.persistence;

import org.springframework.data.repository.Repository;

import java.util.List;

public interface OrderCreationItemRepository
        extends Repository<OrderCreationItemEntity, Long> {

    OrderCreationItemEntity save(OrderCreationItemEntity item);

    List<OrderCreationItemEntity> saveAll(
            Iterable<OrderCreationItemEntity> items);
}
