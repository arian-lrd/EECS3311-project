package ca.yorku.eecs3311.huntassist.presentation.web;

import ca.yorku.eecs3311.huntassist.testing.browser.EphemeralBrowserSession;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Keeps raw browser state out of HttpSession and every persistent store. */
@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
final class EphemeralSessionRegistry {
    private static final long TTL_NANOS = Duration.ofMinutes(30).toNanos();
    private static final int MAX_ENTRIES = 128;

    private final Map<Key, Entry> entries = new ConcurrentHashMap<>();

    void put(String httpSessionId, UUID projectId, EphemeralBrowserSession session) {
        if (httpSessionId == null || httpSessionId.isBlank() || projectId == null) return;
        Key key = new Key(httpSessionId, projectId);
        if (session == null || session.isEmpty()) {
            entries.remove(key);
            return;
        }
        long now = System.nanoTime();
        purge(now);
        if (entries.size() >= MAX_ENTRIES) {
            entries.entrySet().stream().min(Comparator.comparingLong(item -> item.getValue().expiresAt()))
                    .ifPresent(item -> entries.remove(item.getKey(), item.getValue()));
        }
        entries.put(key, new Entry(session, now + TTL_NANOS));
    }

    EphemeralBrowserSession get(String httpSessionId, UUID projectId) {
        if (httpSessionId == null || projectId == null) return EphemeralBrowserSession.empty();
        long now = System.nanoTime();
        Key key = new Key(httpSessionId, projectId);
        Entry entry = entries.get(key);
        if (entry == null) return EphemeralBrowserSession.empty();
        if (entry.expiresAt() <= now) {
            entries.remove(key, entry);
            return EphemeralBrowserSession.empty();
        }
        return entry.session();
    }

    void clear(String httpSessionId, UUID projectId) {
        if (httpSessionId != null && projectId != null) entries.remove(new Key(httpSessionId, projectId));
    }

    private void purge(long now) {
        entries.entrySet().removeIf(item -> item.getValue().expiresAt() <= now);
    }

    @PreDestroy
    void clearAll() { entries.clear(); }

    private record Key(String httpSessionId, UUID projectId) {}
    private record Entry(EphemeralBrowserSession session, long expiresAt) {}
}
