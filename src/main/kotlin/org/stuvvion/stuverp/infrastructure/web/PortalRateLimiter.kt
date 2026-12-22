package org.stuvvion.stuverp.infrastructure.web

import org.springframework.stereotype.Component
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap

/**
 * Límite de intentos por clave en ventana deslizante, en memoria (por instancia). Protege el portal público de abuso básico;
 * detrás de varios nodos debe complementarse con el límite del API gateway.
 */
@Component
class PortalRateLimiter(private val clock: Clock = Clock.systemUTC()) {
    private val hits = ConcurrentHashMap<String, ArrayDeque<Long>>()

    /** true si el intento se permite y queda registrado. */
    fun tryAcquire(key: String, max: Int, windowMillis: Long): Boolean {
        val now = clock.millis()
        val q = hits.computeIfAbsent(key) { ArrayDeque() }
        synchronized(q) {
            while (q.isNotEmpty() && now - q.first() >= windowMillis) q.removeFirst()
            if (q.size >= max) return false
            q.addLast(now)
        }
        if (hits.size > MAX_KEYS) hits.entries.removeIf { (_, v) -> synchronized(v) { v.isEmpty() || now - v.last() >= windowMillis } }
        return true
    }

    private companion object { const val MAX_KEYS = 10_000 }
}
