package bots.identity;

import bots.channels.Channel;
import bots.platform.PlatformIdentityClient;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/integrations/v1/auth/miniapp/pairings")
record PairingController(PairingService pairings, PlatformIdentityClient platform) {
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
    PairingStatus read(@PathVariable UUID id, @RequestHeader(value = "Authorization", required = false) String bearer) {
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
