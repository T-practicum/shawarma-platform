package bots.channels;

import bots.channels.persistence.ChannelRouteRepository;
import bots.web.Failure;
import java.util.Arrays;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChannelRouteService {
    private final ChannelRouteRepository routes;
    private final ChannelRegistry channels;

    public ChannelRouteService(ChannelRouteRepository routes, ChannelRegistry channels) {
        this.routes = routes;
        this.channels = channels;
    }

    @Transactional
    public void link(String subject, long user) {
        routes.link(subject, user, Channel.Provider.fromSubject(subject).prefix());
    }

    public void observeLaunch(Channel.Identity launch) {
        if (launch.writableChat() != null) {
            routes.observe(launch.subject(), launch.writableChat(), launch.observedAt(), true);
        }
    }

    public void observe(Channel.Update update) {
        routes.observe(update.subject(), update.chat(), update.timestamp(), update.available());
    }

    public void markBlocked(String subject, String chat, long observedAt) {
        routes.markBlocked(subject, chat, observedAt);
    }

    public String recipient(long user, Channel.Provider provider) {
        channels.require(provider);
        return routes.recipient(user, provider).orElseThrow(() -> new Failure(409, "NOTIFICATION_CHANNEL_UNAVAILABLE"));
    }

    record Info(Channel.Provider provider, boolean enabled, boolean linked, boolean canNotify) {}

    List<Info> list(long user) {
        return Arrays.stream(Channel.Provider.values())
                .map(provider -> {
                    boolean enabled = channels.isEnabled(provider);
                    var available = routes.availability(user, provider);
                    return new Info(provider, enabled, available.isPresent(), enabled && available.orElse(false));
                })
                .toList();
    }
}
