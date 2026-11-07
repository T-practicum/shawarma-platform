package shawarma.business.kitchen.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface KitchenOrderItemRepository extends Repository<KitchenOrderItemEntity, Long> {

	@Query("""
			select item from KitchenOrderItem item
			join KitchenOrder kitchenOrder on kitchenOrder.id = item.orderId
			where kitchenOrder.placeId = :placeId and item.orderId in :orderIds
			order by item.orderId, item.id
			""")
	List<KitchenOrderItemEntity> findAllByPlaceIdAndOrderIds(
			@Param("placeId") Long placeId, @Param("orderIds") List<Long> orderIds);
}
