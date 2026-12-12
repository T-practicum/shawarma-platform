package bots.notifications;

import bots.channels.Channel;
import bots.channels.ChannelRouteService;
import bots.notifications.persistence.DeliveryQueue;
import bots.notifications.persistence.InboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BotUpdateService {
    private final ChannelRouteService routes;
    private final InboxRepository inbox;
    private final DeliveryQueue queue;

    public BotUpdateService(ChannelRouteService routes, InboxRepository inbox, DeliveryQueue queue) {
        this.routes = routes;
        this.inbox = inbox;
        this.queue = queue;
    }

    @Transactional
    public void receive(Channel.Update update) {
        if (update == null || !inbox.recordIfNew(update.key())) return;
        routes.observe(update);
        if (update.reply() != null) {
            queue.enqueueReply(update);
        }
    }
}
