package org.stuvvion.stuverp.hr

import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.infrastructure.web.PortalRateLimiter
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PortalRateLimiterTest {
    private class MutableClock(var now: Long) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant(): Instant = Instant.ofEpochMilli(now)
    }

    @Test
    fun `limita por clave dentro de la ventana y la libera despues`() {
        val clock = MutableClock(0)
        val l = PortalRateLimiter(clock)
        repeat(3) { assertTrue(l.tryAcquire("ip:1", 3, 1000)) }
        assertFalse(l.tryAcquire("ip:1", 3, 1000))
        assertTrue(l.tryAcquire("ip:2", 3, 1000), "otra clave no se afecta")
        clock.now = 1001
        assertTrue(l.tryAcquire("ip:1", 3, 1000))
    }
}
