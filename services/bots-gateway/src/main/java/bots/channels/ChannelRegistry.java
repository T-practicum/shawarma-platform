package bots.channels;

import bots.web.Failure;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public record ChannelRegistry(List<Channel> enabled) {
    public ChannelRegistry {
        if (enabled.isEmpty()) throw new IllegalArgumentException("Включите хотя бы один канал");
        enabled = List.copyOf(enabled);
    }

    public boolean isEnabled(Channel.Provider provider) {
        return enabled.stream().anyMatch(channel -> channel.provider() == provider);
    }

    public Channel require(Channel.Provider provider) {
        if (provider == null) throw Failure.invalid();
        return enabled.stream()
                .filter(channel -> channel.provider() == provider)
                .findFirst()
                .orElseThrow(Failure::missing);
    }
}
