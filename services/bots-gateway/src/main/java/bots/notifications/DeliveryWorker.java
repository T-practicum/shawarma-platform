package bots.notifications;

import bots.channels.Channel;
import bots.channels.Channel.Provider;
import bots.channels.ChannelRegistry;
import bots.channels.ChannelRouteService;
import bots.notifications.persistence.DeliveryQueue;
import bots.platform.OrderUpdate;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;

@Component
public class DeliveryWorker {
    private static final int MAX_ATTEMPTS = 8;
    private final DeliveryQueue queue;
    private final ChannelRouteService routes;
    private final ChannelRegistry channels;
    private final MeterRegistry metrics;
    private final boolean paused;

    public DeliveryWorker(
            DeliveryQueue queue,
            ChannelRouteService routes,
            ChannelRegistry channels,
            MeterRegistry metrics,
            @Value("${bots.delivery-paused:false}") boolean paused) {
        this.queue = queue;
        this.routes = routes;
        this.channels = channels;
        this.metrics = metrics;
        this.paused = paused;
        metrics.gauge("bots.feed.age.seconds", queue, DeliveryQueue::feedAge);
        metrics.gauge("bots.feed.ready", queue, item -> item.feedReady() ? 1 : 0);
        metrics.gauge("bots.queue.age.seconds", queue, DeliveryQueue::queueAge);
        metrics.gauge("bots.queue.pending", queue, DeliveryQueue::pending);
        metrics.gauge("bots.delivery.paused", this, worker -> worker.deliveryPaused() ? 1 : 0);
        for (Channel channel : channels.enabled()) {
            Provider provider = channel.provider();
            Tags tags = Tags.of("provider", provider.name());
            metrics.gauge("bots.provider.queue.age.seconds", tags, queue, q -> q.queueAge(provider));
            for (var state : Channel.DeliveryState.values()) {
                metrics.counter("bots.delivery", tags.and("result", state.name()));
            }
        }
    }

    @Scheduled(fixedDelayString = "${bots.delivery-ms:300}", initialDelayString = "${bots.initial-ms:0}")
    public void deliverTelegram() {
        deliver(Provider.TELEGRAM);
    }

    @Scheduled(fixedDelayString = "${bots.delivery-ms:300}", initialDelayString = "${bots.initial-ms:0}")
    public void deliverMax() {
        deliver(Provider.MAX);
    }

    private void deliver(Provider provider) {
        // Флаг в БД проверяется в самом UPDATE при захвате задания и ещё раз перед отправкой.
        // Выключенный канал оставляет задания в очереди без расхода попыток.
        if (paused || !channels.isEnabled(provider)) return;
        for (int count = 0; count < 10; count++) {
            var job = queue.claim(provider);
            if (job.isEmpty()) return;
            send(provider, job.get());
        }
    }

    private void send(Provider provider, DeliveryQueue.Job job) {
        if (deliveryPaused() || (job.order() != null && !queue.feedReady())) {
            queue.defer(job);
            return;
        }
        if (job.attempt() > MAX_ATTEMPTS) {
            finish(provider, job, new Channel.Result(Channel.DeliveryState.FAILED, 0));
            return;
        }
        var target = queue.target(job);
        if (target.isEmpty()) {
            finish(provider, job, new Channel.Result(Channel.DeliveryState.CANCELLED, 0));
            return;
        }
        var recipient = target.get();
        // Между захватом задания и чтением получателя клиент мог сменить канал.
        if (!recipient.subject().startsWith(provider.prefix())) {
            queue.defer(job);
            return;
        }
        Channel.Result result;
        try {
            var channel = channels.require(provider);
            result = channel.send(
                    recipient.chat(), new Channel.Message(text(job.order(), recipient), job.order(), job.reply()));
        } catch (RestClientException | JacksonException error) {
            // Провайдер уже мог принять сообщение, поэтому повторная отправка может дать дубль.
            metrics.counter("bots.delivery.ambiguous", "provider", provider.name())
                    .increment();
            result = Channel.Result.retry(0);
        }
        if (finish(provider, job, result) && result.state() == Channel.DeliveryState.BLOCKED) {
            routes.markBlocked(recipient.subject(), recipient.chat(), recipient.observedAt());
        }
    }

    private boolean deliveryPaused() {
        return paused || queue.paused();
    }

    private boolean finish(Provider provider, DeliveryQueue.Job job, Channel.Result result) {
        Channel.DeliveryState state = result.state() == Channel.DeliveryState.PENDING && job.attempt() >= MAX_ATTEMPTS
                ? Channel.DeliveryState.FAILED
                : result.state();
        long delay = Math.max(result.retrySeconds(), 1L << Math.min(job.attempt(), MAX_ATTEMPTS));
        if (!queue.finish(job, state, delay)) return false;
        metrics.counter("bots.delivery", "provider", provider.name(), "result", state.name())
                .increment();
        return true;
    }

    private String text(Long id, DeliveryQueue.Target target) {
        if (id == null) return "Выберите блюдо или посмотрите свои заказы.";
        if (target.status() == OrderUpdate.Status.READY) return "Заказ №" + id + " готов. Можно забирать!";
        String reason = switch (target.reason()) {
            case "OUT_OF_STOCK" -> "Закончились ингредиенты.";
            case "KITCHEN_OVERLOADED" -> "На точке высокая нагрузка.";
            case "TECHNICAL_FAILURE" -> "На точке возникла техническая проблема.";
            case "CLIENT_CANCELLED" -> "По вашей просьбе.";
            case "CLIENT_NO_SHOW" -> "Заказ не забрали вовремя.";
            case null, default -> "";
        };
        return "Заказ №" + id + " отменён. " + reason;
    }
}
