package shawarma.business.place.application;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Запускает пересчёт при старте приложения и затем регулярно, чтобы расписание и паузы работали без запросов. */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "business.place.status-update.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class PlaceStatusScheduler {

	private final PlaceStatusUpdater updater;

	@EventListener(ApplicationReadyEvent.class)
	public void onReady() {
		updater.refreshAll();
	}

	@Scheduled(fixedDelayString = "${business.place.status-update.delay:PT10S}",
			initialDelayString = "${business.place.status-update.delay:PT10S}")
	public void refresh() {
		updater.refreshAll();
	}
}
