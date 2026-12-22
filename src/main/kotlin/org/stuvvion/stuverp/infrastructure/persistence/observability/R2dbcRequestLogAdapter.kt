package org.stuvvion.stuverp.infrastructure.persistence.observability

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOne
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.observability.RequestLog
import org.stuvvion.stuverp.core.model.observability.RequestPoint
import org.stuvvion.stuverp.core.model.observability.RequestTotals
import org.stuvvion.stuverp.core.model.observability.RequestView
import org.stuvvion.stuverp.core.model.observability.RouteStats
import org.stuvvion.stuverp.core.port.output.observability.RequestLogPort
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** Toda consulta filtra por tenant_id. */
@Component
class R2dbcRequestLogAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : RequestLogPort {
    private fun ts(at: Instant) = at.atOffset(ZoneOffset.UTC)
    private fun Readable.long(n: String) = (get(n) as? Number)?.toLong() ?: 0L
    private fun Readable.str(n: String) = get(n, String::class.java)!!
    private fun Readable.at(n: String) = get(n, OffsetDateTime::class.java)!!.toInstant()

    /** Una sola sentencia por lote, con un arreglo por columna. */
    override suspend fun insert(logs: List<RequestLog>) {
        db.sql("""INSERT INTO obs_requests (tenant_id, request_id, method, route, status, duration_ms, user_id, created_at)
            SELECT * FROM unnest(CAST(:t AS uuid[]), CAST(:r AS uuid[]), CAST(:m AS text[]), CAST(:ro AS text[]), CAST(:s AS int[]), CAST(:d AS int[]), CAST(:u AS uuid[]), CAST(:c AS timestamptz[]))""")
            .bind("t", logs.map { it.tenantId.toString() }.toTypedArray()).bind("r", logs.map { it.requestId.toString() }.toTypedArray())
            .bind("m", logs.map { it.method }.toTypedArray()).bind("ro", logs.map { it.route }.toTypedArray())
            .bind("s", logs.map { it.status }.toTypedArray()).bind("d", logs.map { it.durationMs }.toTypedArray())
            .bind("u", logs.map { it.userId?.toString() }.toTypedArray()).bind("c", logs.map { it.createdAt.toString() }.toTypedArray())
            .fetch().awaitRowsUpdated()
    }

    private val errors = "count(*) FILTER (WHERE status BETWEEN 400 AND 499) AS e4, count(*) FILTER (WHERE status >= 500) AS e5"
    private fun percentile(p: Double) = "CAST(percentile_cont($p) WITHIN GROUP (ORDER BY duration_ms) AS bigint)"

    override suspend fun totals(tenantId: UUID, from: Instant, to: Instant): RequestTotals =
        db.sql("SELECT count(*) AS n, $errors, count(DISTINCT user_id) AS users, ${percentile(0.5)} AS p50, ${percentile(0.95)} AS p95 FROM obs_requests WHERE tenant_id = :t AND created_at >= :f AND created_at < :to")
            .bind("t", tenantId).bind("f", ts(from)).bind("to", ts(to))
            .map { r -> RequestTotals(r.long("n"), r.long("e4"), r.long("e5"), r.long("users"), r.long("p50"), r.long("p95")) }.awaitOne()

    /** Incluye los tramos sin actividad. Los días son los de Ecuador, como la fecha contable. */
    override suspend fun series(tenantId: UUID, from: Instant, bucket: String): List<RequestPoint> =
        db.sql("""WITH hits AS (SELECT date_trunc(:b, created_at, '$ZONE') AS at, count(*) AS n, count(*) FILTER (WHERE status >= 500) AS bad
                FROM obs_requests WHERE tenant_id = :t AND created_at >= :f GROUP BY 1)
            SELECT g.at, h.n, h.bad FROM generate_series(date_trunc(:b, CAST(:f AS timestamptz), '$ZONE'), now(), CAST('1 ' || :b AS interval)) AS g(at)
            LEFT JOIN hits h ON h.at = g.at ORDER BY g.at""").bind("b", bucket).bind("t", tenantId).bind("f", ts(from))
            .map { r -> RequestPoint(r.at("at"), r.long("n"), r.long("bad")) }.flow().toList()

    override suspend fun routes(tenantId: UUID, from: Instant, limit: Int): List<RouteStats> =
        db.sql("SELECT method, route, count(*) AS n, $errors, ${percentile(0.95)} AS p95 FROM obs_requests WHERE tenant_id = :t AND created_at >= :f GROUP BY method, route ORDER BY n DESC, route LIMIT :l")
            .bind("t", tenantId).bind("f", ts(from)).bind("l", limit)
            .map { r -> RouteStats(r.str("method"), r.str("route"), r.long("n"), r.long("e4"), r.long("e5"), r.long("p95")) }.flow().toList()

    override suspend fun list(tenantId: UUID, from: Instant, minStatus: Int, before: Long?, limit: Int): List<RequestView> =
        db.sql("SELECT * FROM obs_requests WHERE tenant_id = :t AND created_at >= :f AND status >= :s AND id < :b ORDER BY id DESC LIMIT :l")
            .bind("t", tenantId).bind("f", ts(from)).bind("s", minStatus).bind("b", before ?: Long.MAX_VALUE).bind("l", limit)
            .map { r -> RequestView(r.long("id"), r.get("request_id", UUID::class.java)!!, r.str("method"), r.str("route"), r.long("status").toInt(), r.long("duration_ms").toInt(), r.get("user_id", UUID::class.java), r.at("created_at")) }
            .flow().toList()

    override suspend fun prune(before: Instant) {
        do {
            val n = db.sql("DELETE FROM obs_requests WHERE id IN (SELECT id FROM obs_requests WHERE created_at < :b LIMIT $BATCH)").bind("b", ts(before)).fetch().awaitRowsUpdated()
        } while (n == BATCH)
    }

    private companion object {
        const val ZONE = "America/Guayaquil"
        const val BATCH = 10_000L
    }
}
