package bots.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Component
class RequestLimits implements WebMvcConfigurer, HandlerInterceptor {
    private final Map<String, Integer> counts = new HashMap<>();
    private long minute;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/integrations/v1/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        response.setHeader("Cache-Control", "no-store");
        if (request.getContentLengthLong() > 262144) throw Failure.invalid();
        if (request.getMethod().equals("POST") && request.getRequestURI().startsWith("/integrations/v1/auth/")) {
            String ip = request.getHeader("X-Real-IP");
            limit(ip == null ? request.getRemoteAddr() : ip);
        }
        return true;
    }

    private synchronized void limit(String ip) {
        long current = Instant.now().getEpochSecond() / 60;
        if (minute != current) {
            counts.clear();
            minute = current;
        }
        if (counts.size() >= 50000 || counts.merge(ip, 1, Integer::sum) > 60) throw new Failure(429, "RATE_LIMITED");
    }
}
