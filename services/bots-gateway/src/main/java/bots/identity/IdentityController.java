package bots.identity;

import bots.channels.Channel;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/integrations/v1/auth/miniapp")
record IdentityController(IdentityService identity) {
    record Launch(Channel.Provider provider, String initData) {}

    record Redeem(String miniappTicket) {}

    @PostMapping("/session")
    Object session(@RequestBody Launch request, HttpServletRequest browser, HttpServletResponse response) {
        var exchange = identity.exchange(request.provider(), request.initData(), refreshCookie(browser));
        return write(exchange, response);
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    JsonNode register(@RequestBody Redeem request, HttpServletRequest browser, HttpServletResponse response) {
        var session = identity.register(request.miniappTicket(), refreshCookie(browser));
        response.setHeader(HttpHeaders.SET_COOKIE, session.cookie());
        return session.token();
    }

    @PostMapping("/link")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void link(@RequestBody Redeem request, @RequestHeader(value = "Authorization", required = false) String bearer) {
        identity.link(request.miniappTicket(), bearer);
    }

    private static Object write(IdentityService.Exchange exchange, HttpServletResponse response) {
        if (exchange.cookie() != null) response.setHeader(HttpHeaders.SET_COOKIE, exchange.cookie());
        return exchange.body();
    }

    private static String refreshCookie(HttpServletRequest browser) {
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
