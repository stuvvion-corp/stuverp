package org.stuvvion.stuverp.core.port.output.observability

import org.stuvvion.stuverp.core.model.observability.RequestLog
import org.stuvvion.stuverp.core.model.observability.RequestPoint
import org.stuvvion.stuverp.core.model.observability.RequestTotals
import org.stuvvion.stuverp.core.model.observability.RequestView
import org.stuvvion.stuverp.core.model.observability.RouteStats
import java.time.Instant
import java.util.UUID

interface RequestLogPort {
    suspend fun insert(logs: List<RequestLog>)
    suspend fun totals(tenantId: UUID, from: Instant, to: Instant): RequestTotals
    suspend fun series(tenantId: UUID, from: Instant, bucket: String): List<RequestPoint>
    suspend fun routes(tenantId: UUID, from: Instant, limit: Int): List<RouteStats>
    /** [minStatus] 400 = solo errores; 500 = solo errores del servidor. */
    suspend fun list(tenantId: UUID, from: Instant, minStatus: Int, before: Long?, limit: Int): List<RequestView>
    suspend fun prune(before: Instant)
}
