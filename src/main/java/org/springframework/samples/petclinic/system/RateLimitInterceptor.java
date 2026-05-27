package org.springframework.samples.petclinic.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    private static final int MAX_REQUESTS_PER_MINUTE = 100;
    private static final Map<String, RequestCounter> requestCounts = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String clientIp = getClientIpAddress(request);
        
        RequestCounter counter = requestCounts.computeIfAbsent(clientIp, k -> new RequestCounter());
        
        synchronized (counter) {
            LocalDateTime now = LocalDateTime.now();
            
            if (counter.windowStart == null || ChronoUnit.MINUTES.between(counter.windowStart, now) >= 1) {
                counter.windowStart = now;
                counter.count.set(1);
                return true;
            }
            
            if (counter.count.incrementAndGet() > MAX_REQUESTS_PER_MINUTE) {
                sendRateLimitExceededResponse(response);
                return false;
            }
        }
        
        cleanupExpiredEntries();
        return true;
    }

    private String getClientIpAddress(HttpServletRequest request) {
        String xForwardedFor = request.getHeader("X-Forwarded-For");
        if (xForwardedFor != null && !xForwardedFor.isEmpty()) {
            return xForwardedFor.split(",")[0].trim();
        }
        
        String xRealIp = request.getHeader("X-Real-IP");
        if (xRealIp != null && !xRealIp.isEmpty()) {
            return xRealIp;
        }
        
        return request.getRemoteAddr();
    }

    private void sendRateLimitExceededResponse(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        
        Map<String, Object> errorBody = Map.of(
            "error", "Rate limit exceeded",
            "message", "Too many requests. Maximum " + MAX_REQUESTS_PER_MINUTE + " requests per minute allowed.",
            "status", HttpStatus.TOO_MANY_REQUESTS.value(),
            "timestamp", LocalDateTime.now().toString()
        );
        
        response.getWriter().write(objectMapper.writeValueAsString(errorBody));
    }

    private void cleanupExpiredEntries() {
        LocalDateTime cutoff = LocalDateTime.now().minus(2, ChronoUnit.MINUTES);
        requestCounts.entrySet().removeIf(entry -> {
            RequestCounter counter = entry.getValue();
            return counter.windowStart != null && counter.windowStart.isBefore(cutoff);
        });
    }

    private static class RequestCounter {
        private volatile LocalDateTime windowStart;
        private final AtomicInteger count = new AtomicInteger(0);
    }
}