package bots;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/integrations/v1/auth/miniapp/pairings")
record Pairings(PairingService pairings, Platform platform) {
    record Create(Channel.Provider provider) {}

    record Claim(String pairingCode, String initData) {}

    record Confirm(String comparisonCode) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    PairingService.Created create(
            @RequestHeader(value = "Authorization", required = false) String bearer, @RequestBody Create request) {
        return pairings.create(platform.me(bearer), request.provider());
    }

    @PostMapping("/claim")
    Map<String, String> claim(@RequestBody Claim request) {
        return Map.of("state", "CLAIMED", "comparison_code", pairings.claim(request.pairingCode(), request.initData()));
    }

    @GetMapping("/{id}")
    PairingService.Status read(
            @PathVariable UUID id, @RequestHeader(value = "Authorization", required = false) String bearer) {
        return pairings.status(id, platform.me(bearer));
    }

    @PostMapping("/{id}/confirm")
    Map<String, String> confirm(
            @PathVariable UUID id,
            @RequestBody Confirm request,
            @RequestHeader(value = "Authorization", required = false) String bearer) {
        pairings.confirm(id, platform.me(bearer), request.comparisonCode(), bearer);
        return Map.of("state", "CONFIRMED");
    }
}

@Service
record PairingService(Channels channels, Platform platform, Routes routes, JdbcClient db) {
    enum State {
        PENDING,
        CLAIMED,
        CONFIRMED,
        EXPIRED,
        CONFLICT
    }

    record Created(UUID pairingId, String launchUrl, int expiresIn) {}

    record Status(State state, Channel.Provider provider, OffsetDateTime expiresAt, String comparisonCode) {}

    Created create(long user, Channel.Provider provider) {
        Channel target = channels.require(provider);
        String code = OneTimeCodes.opaque();
        UUID id = db.sql("INSERT INTO pairings(digest,user_id,provider) VALUES (?,?,?) RETURNING id")
                .params(OneTimeCodes.digest(code), user, target.provider().name())
                .query(UUID.class)
                .single();
        return new Created(id, target.launchUrl("link_" + code), 300);
    }

    String claim(String pairingCode, String initData) {
        String digest = OneTimeCodes.digest(pairingCode);
        String provider = db.sql("SELECT provider FROM pairings WHERE digest=? AND expires_at>now()")
                .param(digest)
                .query(String.class)
                .optional()
                .orElseThrow(Failure::unauthorized);
        var identity = channels.require(Channel.Provider.valueOf(provider)).verify(initData);
        String comparison = db.sql("""
                UPDATE pairings SET state='CLAIMED',subject=?,comparison_code=coalesce(comparison_code,?)
                WHERE digest=? AND expires_at>now() AND (state='PENDING' OR (state='CLAIMED' AND subject=?))
                RETURNING comparison_code
                """)
                .params(identity.subject(), OneTimeCodes.comparison(), digest, identity.subject())
                .query(String.class)
                .optional()
                .orElseThrow(PairingService::conflict);
        if (identity.writableChat() != null)
            routes.observe(identity.subject(), identity.writableChat(), identity.observedAt(), true);
        return comparison;
    }

    Status status(UUID id, long user) {
        return db.sql("""
                SELECT CASE WHEN expires_at<=now() AND state IN ('PENDING','CLAIMED') THEN 'EXPIRED'
                            WHEN state='CONFIRMING' THEN 'CLAIMED' ELSE state END,
                       provider,expires_at,comparison_code FROM pairings WHERE id=? AND user_id=?
                """)
                .params(id, user)
                .query((row, index) -> new Status(
                        State.valueOf(row.getString(1)),
                        Channel.Provider.valueOf(row.getString(2)),
                        row.getObject(3, OffsetDateTime.class),
                        row.getString(4)))
                .optional()
                .orElseThrow(Failure::missing);
    }

    void confirm(UUID id, long user, String comparison, String bearer) {
        Status current = status(id, user);
        if (comparison == null || !comparison.equals(current.comparisonCode())) throw conflict();
        if (current.state() == State.CONFIRMED) return;
        UUID lease = UUID.randomUUID();
        var claim = db.sql("""
                UPDATE pairings SET state='CONFIRMING',lease_id=?,lease_until=now()+interval '60 seconds'
                WHERE id=? AND user_id=? AND comparison_code=?
                AND ((state='CLAIMED' AND expires_at>now())
                    OR (state='CONFIRMING' AND (lease_until IS NULL OR lease_until<=now())))
                RETURNING subject,expires_at<=now()
                """)
                .params(lease, id, user, comparison)
                .query((row, index) -> new Pending(row.getString(1), row.getBoolean(2)))
                .optional();
        if (claim.isEmpty()) {
            if (status(id, user).state() == State.CONFIRMED) return;
            throw conflict();
        }
        try {
            var pending = claim.get();
            if (pending.expired()) {
                if (!hasOwner(pending.subject(), user)) {
                    if (!finish(id, lease, "EXPIRED")) throw Failure.unavailable();
                    throw conflict();
                }
            } else {
                platform.link(pending.subject(), bearer);
            }
            routes.link(pending.subject(), user);
            if (!finish(id, lease, "CONFIRMED")) throw Failure.unavailable();
        } catch (RuntimeException error) {
            try {
                boolean rejected = error instanceof Failure failure && failure.status == 409;
                finish(id, lease, rejected ? "CONFLICT" : "CONFIRMING");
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

    private boolean finish(UUID id, UUID lease, String state) {
        return db.sql("UPDATE pairings SET state=?,lease_id=NULL,lease_until=NULL WHERE id=? AND lease_id=?")
                        .params(state, id, lease)
                        .update()
                == 1;
    }

    private record Pending(String subject, boolean expired) {}

    private static Failure conflict() {
        return new Failure(409, "MINIAPP_PAIRING_CONFLICT");
    }
}
