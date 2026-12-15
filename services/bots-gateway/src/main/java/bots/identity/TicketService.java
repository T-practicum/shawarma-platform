package bots.identity;

import bots.identity.persistence.TicketRepository;
import bots.identity.persistence.TicketRepository.Claim;
import bots.identity.persistence.TicketRepository.Operation;
import bots.web.Failure;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Service;

@Service
public record TicketService(TicketRepository tickets) {
    public String issue(String subject, String name) {
        String ticket = OneTimeCodes.opaque();
        tickets.issue(OneTimeCodes.digest(ticket), subject, name);
        return ticket;
    }

    public <T> T redeem(String digest, Operation operation, Long actor, Function<Claim, T> action) {
        UUID lease = UUID.randomUUID();
        var claim = tickets.claim(digest, operation, actor, lease).orElseThrow(() -> rejected(digest));
        try {
            T result = action.apply(claim);
            if (!tickets.finish(digest, lease, true)) throw Failure.unavailable();
            return result;
        } catch (RuntimeException failure) {
            try {
                boolean conflict = failure instanceof Failure error && error.status == 409;
                tickets.finish(digest, lease, conflict);
            } catch (RuntimeException releaseFailure) {
                failure.addSuppressed(releaseFailure);
            }
            throw failure;
        }
    }

    private Failure rejected(String digest) {
        return tickets.usedIfValid(digest)
                .map(used -> new Failure(409, used ? "MINIAPP_TICKET_USED" : "MINIAPP_TICKET_IN_PROGRESS"))
                .orElseGet(Failure::unauthorized);
    }
}
