package bots.channels;

import bots.platform.PlatformIdentityClient;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
record ChannelController(ChannelRouteService routes, PlatformIdentityClient platform) {
    @GetMapping("/integrations/v1/me/bot-channels")
    Map<String, List<ChannelRouteService.Info>> list(
            @RequestHeader(value = "Authorization", required = false) String bearer) {
        return Map.of("channels", routes.list(platform.me(bearer)));
    }
}
