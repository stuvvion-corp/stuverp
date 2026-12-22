package org.stuvvion.stuverp.core.service.observability

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.gl.GlForbiddenException
import org.stuvvion.stuverp.core.model.observability.ObservabilityOverview
import org.stuvvion.stuverp.core.model.observability.ObservabilityPeriod
import org.stuvvion.stuverp.core.model.observability.RequestLog
import org.stuvvion.stuverp.core.model.observability.RequestPage
import org.stuvvion.stuverp.core.port.output.observability.RequestLogPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicLong

/** Cola entre la petición y la base: registrar nunca espera ni hace fallar una petición. Si se llena, se descartan registros. */
@Component
class RequestLogBuffer(private val logs: RequestLogPort) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val queue = ArrayBlockingQueue<RequestLog>(10_000)
    private val dropped = AtomicLong()

    fun record(entry: RequestLog) { if (!queue.offer(entry)) dropped.incrementAndGet() }

    suspend fun flush(batch: Int = 500) {
        dropped.getAndSet(0).takeIf { it > 0 }?.let { log.warn("observabilidad: {} registros descartados, cola llena", it) }
        do {
            val items = ArrayList<RequestLog>(batch)
            if (queue.drainTo(items, batch) > 0) logs.insert(items)
        } while (items.size == batch)
    }
}

/** Uso y errores del ERP por organización. Solo OWNER: muestra la actividad de las personas. */
@Service
class ObservabilityService(private val access: ErpAccessService, private val logs: RequestLogPort) {

    suspend fun overview(period: ObservabilityPeriod): ObservabilityOverview {
        val tenant = ownerTenant()
        val now = Instant.now()
        val from = now.minus(period.length)
        return ObservabilityOverview(
            period.key, from, logs.totals(tenant, from, now), logs.totals(tenant, from.minus(period.length), from),
            logs.series(tenant, from, period.bucket), logs.routes(tenant, from, 15),
        )
    }

    suspend fun requests(period: ObservabilityPeriod, minStatus: Int, before: Long?, limit: Int): RequestPage {
        val size = limit.coerceIn(1, 200)
        val rows = logs.list(ownerTenant(), Instant.now().minus(period.length), minStatus, before, size + 1)
        return RequestPage(rows.take(size), if (rows.size > size) rows[size - 1].id else null)
    }

    private suspend fun ownerTenant(): UUID {
        val actor = access.currentActor()
        if (!actor.isOwner) throw GlForbiddenException("Solo el propietario de la organización puede ver la observabilidad")
        return actor.tenantId
    }
}
