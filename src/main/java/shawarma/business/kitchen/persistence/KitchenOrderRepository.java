package shawarma.business.kitchen.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import shawarma.shared.order.OrderStatus;

public interface KitchenOrderRepository extends Repository<KitchenOrderEntity, Long> {

	@Query("""
			select kitchenOrder from KitchenOrder kitchenOrder
			where kitchenOrder.placeId = :placeId
			and kitchenOrder.status in (
				shawarma.shared.order.OrderStatus.ACCEPTED,
				shawarma.shared.order.OrderStatus.COOKING,
				shawarma.shared.order.OrderStatus.READY)
			order by kitchenOrder.createdAt, kitchenOrder.id
			""")
	List<KitchenOrderEntity> findActiveByPlaceId(@Param("placeId") Long placeId);

	List<KitchenOrderEntity> findByPlaceIdAndStatusOrderByCreatedAtAscIdAsc(Long placeId, OrderStatus status);

	Optional<KitchenOrderEntity> findByIdAndPlaceId(Long id, Long placeId);

	@Query("SELECT kitchenOrder.placeId FROM KitchenOrder kitchenOrder WHERE kitchenOrder.id = :id")
	Optional<Long> findPlaceId(@Param("id") Long id);
}
