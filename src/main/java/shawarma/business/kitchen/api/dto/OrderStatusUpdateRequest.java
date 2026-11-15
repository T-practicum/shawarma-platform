package shawarma.business.kitchen.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import org.hibernate.validator.constraints.CodePointLength;
import shawarma.business.kitchen.application.KitchenOrderStatusService;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;

/** Различает отсутствие сведений об отмене и их явный null. */
@Schema(description = "При CANCELLED обязательна ненулевая cancellation_reason; cancellation_comment необязателен и допускает null. "
		+ "При COOKING, READY и COMPLETED оба поля отмены нельзя передавать, в том числе со значением null.")
public class OrderStatusUpdateRequest {

	@Getter
	@NotNull
	@Schema(implementation = String.class, allowableValues = {"COOKING", "READY", "COMPLETED", "CANCELLED"})
	private OrderStatus status;

	@Getter
	private CancellationReason cancellationReason;

	@Getter
	@CodePointLength(max = KitchenOrderStatusService.MAX_CANCELLATION_COMMENT_LENGTH)
	@Schema(nullable = true, maxLength = KitchenOrderStatusService.MAX_CANCELLATION_COMMENT_LENGTH)
	private String cancellationComment;

	private boolean cancellationDetailsPresent;

	@JsonSetter("status")
	public void setStatus(Object value) {
		if (!(value instanceof String text)) {
			throw new IllegalArgumentException("status должен быть строкой");
		}
		status = OrderStatus.valueOf(text);
	}

	@JsonSetter("cancellation_reason")
	public void setCancellationReason(Object value) {
		cancellationDetailsPresent = true;
		if (value != null && !(value instanceof String)) {
			throw new IllegalArgumentException("cancellation_reason должен быть строкой");
		}
		cancellationReason = value == null ? null : CancellationReason.valueOf((String) value);
	}

	@JsonSetter("cancellation_comment")
	public void setCancellationComment(Object value) {
		cancellationDetailsPresent = true;
		if (value != null && !(value instanceof String)) {
			throw new IllegalArgumentException("cancellation_comment должен быть строкой или null");
		}
		cancellationComment = (String) value;
	}

	@JsonIgnore
	@AssertTrue(message = "Недопустимый статус или сведения об отмене")
	public boolean isValidRequest() {
		if (status == null) {
			return false;
		}
		return switch (status) {
			case COOKING, READY, COMPLETED -> !cancellationDetailsPresent;
			case CANCELLED -> cancellationReason != null;
			default -> false;
		};
	}
}
