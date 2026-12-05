package com.codecollab.security;

import com.codecollab.exception.TooManyRequestsException;
import org.springframework.stereotype.Service;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

/**
 * Bounded in-memory fixed-window rate limiter for HTTP auth/room endpoints and STOMP actions.
 */
@Service
public class RateLimiterService {

    static final int MAX_BUCKETS = 50_000;
    private static final int EVICTION_CHECK_INTERVAL = 256;

    public static final int AUTH_LOGIN_MAX_REQUESTS = 10;
    public static final long AUTH_LOGIN_WINDOW_MS = 60_000L;

    public static final int AUTH_REGISTER_MAX_REQUESTS = 5;
    public static final long AUTH_REGISTER_WINDOW_MS = 60_000L;

    public static final int ROOM_JOIN_MAX_REQUESTS = 20;
    public static final long ROOM_JOIN_WINDOW_MS = 60_000L;

    public static final int STOMP_CHAT_MAX_REQUESTS = 30;
    public static final long STOMP_CHAT_WINDOW_MS = 10_000L;

    public static final int STOMP_CODE_MAX_REQUESTS = 120;
    public static final long STOMP_CODE_WINDOW_MS = 10_000L;

    public static final int STOMP_CURSOR_MAX_REQUESTS = 200;
    public static final long STOMP_CURSOR_WINDOW_MS = 10_000L;

    public static final int STOMP_CALL_SIGNAL_MAX_REQUESTS = 150;
    public static final long STOMP_CALL_SIGNAL_WINDOW_MS = 10_000L;

    public static final int STOMP_LIFECYCLE_MAX_REQUESTS = 20;
    public static final long STOMP_LIFECYCLE_WINDOW_MS = 30_000L;

    private static final class WindowBucket {
        final long windowStartMs;
        final long windowMs;
        int count;

        WindowBucket(long windowStartMs, long windowMs) {
            this.windowStartMs = windowStartMs;
            this.windowMs = windowMs;
            this.count = 0;
        }
    }

    private final ConcurrentHashMap<String, WindowBucket> buckets = new ConcurrentHashMap<>();
    private final AtomicInteger opCounter = new AtomicInteger(0);
    private final LongSupplier clockMs;

    public RateLimiterService() {
        this(System::currentTimeMillis);
    }

    RateLimiterService(LongSupplier clockMs) {
        this.clockMs = clockMs;
    }

    public boolean tryAcquire(String key, int maxRequests, long windowMs) {
        if (key == null || key.isBlank() || maxRequests <= 0 || windowMs <= 0) {
            return true;
        }
        long now = clockMs.getAsLong();

        if (opCounter.incrementAndGet() % EVICTION_CHECK_INTERVAL == 0 || buckets.size() >= MAX_BUCKETS) {
            evictExpired(now);
        }

        final boolean[] allowed = {false};
        buckets.compute(key, (k, existing) -> {
            if (existing == null || now - existing.windowStartMs >= windowMs || existing.windowMs != windowMs) {
                WindowBucket fresh = new WindowBucket(now, windowMs);
                fresh.count = 1;
                allowed[0] = true;
                return fresh;
            }
            if (existing.count < maxRequests) {
                existing.count++;
                allowed[0] = true;
            }
            return existing;
        });
        return allowed[0];
    }

    public void checkOrThrow(String key, int maxRequests, long windowMs, String message) {
        if (!tryAcquire(key, maxRequests, windowMs)) {
            throw new TooManyRequestsException(message);
        }
    }

    private void evictExpired(long now) {
        Iterator<Map.Entry<String, WindowBucket>> iterator = buckets.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, WindowBucket> entry = iterator.next();
            WindowBucket bucket = entry.getValue();
            if (now - bucket.windowStartMs >= bucket.windowMs) {
                iterator.remove();
            }
        }
        if (buckets.size() > MAX_BUCKETS) {
            Iterator<String> trim = buckets.keySet().iterator();
            while (buckets.size() > MAX_BUCKETS && trim.hasNext()) {
                trim.next();
                trim.remove();
            }
        }
    }
}
