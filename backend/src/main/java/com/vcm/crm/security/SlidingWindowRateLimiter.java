package com.vcm.crm.security;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Limitador de tasa simple, en memoria, de ventana deslizante (sin dependencias nuevas).
 *
 * Cada clave guarda los instantes de sus eventos recientes; los que salen de la ventana se
 * descartan. Las claves inactivas se eliminan periódicamente para que el mapa no crezca sin
 * límite. Al ser en memoria, el contador es por instancia y se reinicia al reiniciar la app
 * (suficiente para frenar fuerza bruta/abuso en un despliegue de una sola instancia).
 */
public class SlidingWindowRateLimiter {

    private static final long CLEANUP_INTERVAL_MS = 60_000L;
    private static final int  MAX_KEYS = 50_000; // tope duro anti-agotamiento de memoria

    private final int maxEvents;
    private final long windowMs;
    private final Map<String, Deque<Long>> events = new ConcurrentHashMap<>();
    private final AtomicLong lastCleanup = new AtomicLong(System.currentTimeMillis());

    public SlidingWindowRateLimiter(int maxEvents, long windowMs) {
        this.maxEvents = maxEvents;
        this.windowMs = windowMs;
    }

    /** true si la clave ya alcanzó el máximo de eventos dentro de la ventana (no registra nada). */
    public boolean isBlocked(String key) {
        cleanupIfNeeded();
        Deque<Long> q = events.get(key);
        if (q == null) return false;
        synchronized (q) {
            prune(q, System.currentTimeMillis());
            return q.size() >= maxEvents;
        }
    }

    /** Registra un evento (p. ej. un intento fallido). */
    public void record(String key) {
        cleanupIfNeeded();
        if (events.size() >= MAX_KEYS && !events.containsKey(key)) {
            return; // bajo ataque de claves únicas: no crecer más; el cleanup liberará espacio
        }
        Deque<Long> q = events.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            long now = System.currentTimeMillis();
            prune(q, now);
            q.addLast(now);
        }
    }

    /**
     * Registra el evento solo si aún hay cupo. Devuelve false (y no registra) si se superó el límite.
     * Útil para limitar peticiones (no solo fallos).
     */
    public boolean tryAcquire(String key) {
        cleanupIfNeeded();
        Deque<Long> q = events.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            long now = System.currentTimeMillis();
            prune(q, now);
            if (q.size() >= maxEvents) return false;
            q.addLast(now);
            return true;
        }
    }

    public void reset(String key) {
        events.remove(key);
    }

    /** Segundos hasta que se libere el evento más antiguo de la ventana (para Retry-After). */
    public long retryAfterSeconds(String key) {
        Deque<Long> q = events.get(key);
        if (q == null) return 1L;
        synchronized (q) {
            Long oldest = q.peekFirst();
            if (oldest == null) return 1L;
            long ms = (oldest + windowMs) - System.currentTimeMillis();
            return Math.max(1L, (ms + 999) / 1000);
        }
    }

    private void prune(Deque<Long> q, long now) {
        while (!q.isEmpty() && now - q.peekFirst() >= windowMs) {
            q.pollFirst();
        }
    }

    private void cleanupIfNeeded() {
        long now = System.currentTimeMillis();
        long last = lastCleanup.get();
        if (now - last < CLEANUP_INTERVAL_MS || !lastCleanup.compareAndSet(last, now)) return;
        Iterator<Map.Entry<String, Deque<Long>>> it = events.entrySet().iterator();
        while (it.hasNext()) {
            Deque<Long> q = it.next().getValue();
            synchronized (q) {
                prune(q, now);
                if (q.isEmpty()) it.remove();
            }
        }
    }
}
