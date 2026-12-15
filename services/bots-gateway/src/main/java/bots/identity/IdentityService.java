package bots.identity;

import bots.channels.Channel;
import bots.channels.ChannelRegistry;
import bots.channels.ChannelRouteService;
import bots.identity.persistence.TicketRepository.Operation;
import bots.platform.PlatformIdentityClient;
import bots.platform.PlatformIdentityClient.Session;
import bots.web.Failure;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
record IdentityService(
        PlatformIdentityClient platform, ChannelRegistry channels, ChannelRouteService routes, TicketService tickets) {
    record Exchange(Object body, String cookie) {}

    Exchange exchange(Channel.Provider provider, String initData, String refreshCookie) {
        var identity = channels.require(provider).verify(initData);
        routes.observeLaunch(identity);
        try {
            var session = open(identity.subject(), null, refreshCookie);
            return new Exchange(Map.of("state", "AUTHENTICATED", "session", session.token()), session.cookie());
        } catch (Failure failure) {
            if (!"EXTERNAL_IDENTITY_NOT_LINKED".equals(failure.code)) throw failure;
            String ticket = tickets.issue(identity.subject(), identity.name());
            return new Exchange(Map.of("state", "ACCOUNT_REQUIRED", "miniapp_ticket", ticket, "expires_in", 300), null);
        }
    }

    Session register(String ticket, String refreshCookie) {
        return tickets.redeem(OneTimeCodes.digest(ticket), Operation.REGISTER, null, claim -> {
            if (claim.retry()) {
                try {
                    return open(claim.subject(), null, refreshCookie);
                } catch (Failure failure) {
                    if (!"EXTERNAL_IDENTITY_NOT_LINKED".equals(failure.code)) throw failure;
                }
            }
            return open(claim.subject(), claim.name(), refreshCookie);
        });
    }

    void link(String ticket, String bearer) {
        String digest = OneTimeCodes.digest(ticket);
        long user = platform.me(bearer);
        tickets.redeem(digest, Operation.LINK, user, claim -> {
            platform.link(claim.subject(), bearer);
            routes.link(claim.subject(), user);
            return null;
        });
    }

    private Session open(String subject, String name, String refreshCookie) {
        var session = platform.session(subject, name, refreshCookie);
        routes.link(
                subject,
                platform.me("Bearer " + session.token().path("access_token").asString()));
        return session;
    }
}
