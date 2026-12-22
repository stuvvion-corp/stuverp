package org.stuvvion.stuverp.infrastructure.observability

import jakarta.annotation.PreDestroy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.annotation.Lazy
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.port.output.observability.RequestLogPort
import org.stuvvion.stuverp.core.service.observability.RequestLogBuffer
import java.time.Duration
import java.time.Instant

/** Guarda la cola de registros y borra los que superan la retención. No perezoso: nadie lo inyecta. */
@Component
@Lazy(false)
class ObservabilityWorker(
    private val buffer: RequestLogBuffer, private val logs: RequestLogPort,
    @Value("\${app.observability.retention-days:60}") private val retentionDays: Long,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        every(Duration.ofSeconds(2)) { buffer.flush() }
        every(Duration.ofHours(6)) { logs.prune(Instant.now().minus(Duration.ofDays(retentionDays))) }
    }

    private fun every(interval: Duration, task: suspend () -> Unit) = scope.launch {
        while (isActive) {
            try { task() } catch (e: CancellationException) { throw e } catch (e: Exception) { log.warn("observabilidad: {}", e.javaClass.simpleName) }
            delay(interval.toMillis())
        }
    }

    /** Lo pendiente al apagar no se pierde en cada despliegue. */
    @PreDestroy
    fun stop() {
        scope.cancel()
        runBlocking { runCatching { buffer.flush() } }
    }
}
