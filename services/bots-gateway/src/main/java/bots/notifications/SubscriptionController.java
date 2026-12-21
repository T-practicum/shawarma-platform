package bots.notifications;

import bots.channels.ChannelRouteService;
import bots.notifications.OrderSubscriptionService.Subscription;
import bots.platform.PlatformIdentityClient;
import bots.platform.PlatformOrdersClient;
import bots.web.Failure;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/integrations/v1/orders/{orderId}/subscription")
record SubscriptionController(
        PlatformIdentityClient identity,
        PlatformOrdersClient platform,
        ChannelRouteService routes,
        OrderSubscriptionService subscriptions) {
    @GetMapping
    Subscription read(
            @PathVariable long orderId, @RequestHeader(value = "Authorization", required = false) String bearer) {
        platform.order(orderId, bearer);
        return subscriptions.get(orderId, identity.me(bearer));
    }

    @PutMapping
    Subscription change(
            @PathVariable long orderId,
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @RequestBody Subscription input) {
        if (input.enabled() == null || input.enabled() != (input.provider() != null)) throw Failure.invalid();
        long user = identity.me(bearer);
        var card = platform.order(orderId, bearer);
        String subject = input.enabled() ? routes.recipient(user, input.provider()) : null;
        return subscriptions.change(user, card, subject);
    }
}
