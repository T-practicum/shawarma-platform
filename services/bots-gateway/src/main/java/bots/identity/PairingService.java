package bots.identity;

import bots.channels.Channel;
import bots.channels.ChannelRegistry;
import bots.channels.ChannelRouteService;
import bots.identity.PairingStatus.State;
import bots.identity.persistence.PairingRepository;
import bots.platform.PlatformIdentityClient;
import bots.web.Failure;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
record PairingService(
        ChannelRegistry channels,
        PlatformIdentityClient platform,
        ChannelRouteService routes,
        PairingRepository pairings) {
    record Created(UUID pairingId, String launchUrl, int expiresIn) {}

    Created create(long user, Channel.Provider provider) {
        Channel target = channels.require(provider);
        String code = OneTimeCodes.opaque();
        UUID id = pairings.create(OneTimeCodes.digest(code), user, provider);
        return new Created(id, target.launchUrl("link_" + code), 300);
    }

    String claim(String pairingCode, String initData) {
        String digest = OneTimeCodes.digest(pairingCode);
        var provider = pairings.findProvider(digest).orElseThrow(Failure::unauthorized);
        var identity = channels.require(provider).verify(initData);
        String comparison = pairings.claim(digest, identity.subject(), OneTimeCodes.comparison())
                .orElseThrow(PairingService::conflict);
        routes.observeLaunch(identity);
        return comparison;
    }

    PairingStatus status(UUID id, long user) {
        return pairings.findStatus(id, user).orElseThrow(Failure::missing);
    }

    void confirm(UUID id, long user, String comparison, String bearer) {
        PairingStatus current = status(id, user);
        if (comparison == null || !comparison.equals(current.comparisonCode())) throw conflict();
        if (current.state() == State.CONFIRMED) return;
        UUID lease = UUID.randomUUID();
        var claim = pairings.beginConfirmation(id, user, comparison, lease);
        if (claim.isEmpty()) {
            if (status(id, user).state() == State.CONFIRMED) return;
            throw conflict();
        }
        try {
            var pending = claim.get();
            // После истечения срока можно только сверить результат предыдущей попытки.
            if (pending.expired()) {
                if (!hasOwner(pending.subject(), user)) {
                    if (!pairings.finish(id, lease, "EXPIRED")) throw Failure.unavailable();
                    throw conflict();
                }
            } else {
                platform.link(pending.subject(), bearer);
            }
            routes.link(pending.subject(), user);
            if (!pairings.finish(id, lease, "CONFIRMED")) throw Failure.unavailable();
        } catch (RuntimeException error) {
            try {
                boolean rejected = error instanceof Failure failure && failure.status == 409;
                pairings.finish(id, lease, rejected ? "CONFLICT" : "CONFIRMING");
            } catch (RuntimeException releaseFailure) {
                error.addSuppressed(releaseFailure);
            }
            throw error;
        }
    }

    private boolean hasOwner(String subject, long user) {
        try {
            if (platform.owner(subject) != user) throw conflict();
            return true;
        } catch (Failure failure) {
            if ("EXTERNAL_IDENTITY_NOT_LINKED".equals(failure.code)) return false;
            throw failure;
        }
    }

    private static Failure conflict() {
        return new Failure(409, "MINIAPP_PAIRING_CONFLICT");
    }
}
