package bots.identity;

import bots.channels.Channel;
import java.time.OffsetDateTime;

public record PairingStatus(State state, Channel.Provider provider, OffsetDateTime expiresAt, String comparisonCode) {
    public enum State {
        PENDING,
        CLAIMED,
        CONFIRMED,
        EXPIRED,
        CONFLICT
    }
}
