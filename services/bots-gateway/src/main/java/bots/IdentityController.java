package bots;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/integrations/v1/auth/miniapp")
record IdentityController(Channels channels, Routes routes, IdentityService identity) {
    record Launch(Channel.Provider provider, String initData) {}

    record Redeem(String miniappTicket) {}

    @PostMapping("/session")
    Object session(@RequestBody Launch request, HttpServletRequest browser, HttpServletResponse response) {
        var launch = channels.require(request.provider()).verify(request.initData());
        if (launch.writableChat() != null)
            routes.observe(launch.subject(), launch.writableChat(), launch.observedAt(), true);
        var exchange = identity.exchange(new Tickets.Identity(launch.subject(), launch.name()), refreshCookie(browser));
        return write(exchange, response);
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    JsonNode register(@RequestBody Redeem request, HttpServletRequest browser, HttpServletResponse response) {
        var session = identity.register(OneTimeCodes.digest(request.miniappTicket()), refreshCookie(browser));
        response.setHeader(HttpHeaders.SET_COOKIE, session.cookie());
        return session.token();
    }

    @PostMapping("/link")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void link(@RequestBody Redeem request, @RequestHeader(value = "Authorization", required = false) String bearer) {
        identity.link(OneTimeCodes.digest(request.miniappTicket()), bearer);
    }

    static Object write(IdentityService.Exchange exchange, HttpServletResponse response) {
        if (exchange.cookie() != null) response.setHeader(HttpHeaders.SET_COOKIE, exchange.cookie());
        return exchange.body();
    }

    static String refreshCookie(HttpServletRequest browser) {
        if (browser.getCookies() == null) return null;
        for (Cookie cookie : browser.getCookies()) {
            if (cookie.getName().matches("(?:__Host-)?shawarma_customer_refresh")
                    && cookie.getValue().matches("[A-Za-z0-9_-]{43}")) {
                return cookie.getName() + "=" + cookie.getValue();
            }
        }
        return null;
    }
}
