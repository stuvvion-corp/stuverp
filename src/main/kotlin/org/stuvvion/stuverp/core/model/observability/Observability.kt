package org.stuvvion.stuverp.core.model.observability

import org.stuvvion.stuverp.core.model.gl.GlValidationException
import java.time.Duration
import java.time.Instant
import java.util.UUID

enum class ObservabilityPeriod(val key: String, val length: Duration, val bucket: String) {
    DAY("24h", Duration.ofDays(1), "hour"), WEEK("7d", Duration.ofDays(7), "day"), MONTH("30d", Duration.ofDays(30), "day");

    companion object {
        fun of(raw: String?) = if (raw.isNullOrBlank()) WEEK else entries.firstOrNull { it.key == raw }
            ?: throw GlValidationException("period debe ser ${entries.joinToString { it.key }}")
    }
}

/** Petición terminada. [route] es el patrón (`/api/v1/hr/employees/{id}`), nunca la ruta real. */
data class RequestLog(
    val tenantId: UUID, val requestId: UUID, val method: String, val route: String, val status: Int, val durationMs: Int, val userId: UUID?, val createdAt: Instant,
)

data class RequestTotals(val requests: Long, val errors4xx: Long, val errors5xx: Long, val users: Long, val p50Ms: Long, val p95Ms: Long)
data class RequestPoint(val at: Instant, val requests: Long, val errors: Long)
data class RouteStats(val method: String, val route: String, val requests: Long, val errors4xx: Long, val errors5xx: Long, val p95Ms: Long)
data class RequestView(val id: Long, val requestId: UUID, val method: String, val route: String, val status: Int, val durationMs: Int, val userId: UUID?, val createdAt: Instant)
data class RequestPage(val items: List<RequestView>, val nextBefore: Long?)
data class ObservabilityOverview(
    val period: String, val from: Instant, val totals: RequestTotals, val previous: RequestTotals, val series: List<RequestPoint>, val routes: List<RouteStats>,
)
