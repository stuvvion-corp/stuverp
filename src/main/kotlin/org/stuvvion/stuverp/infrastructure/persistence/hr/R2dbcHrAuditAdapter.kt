package org.stuvvion.stuverp.infrastructure.persistence.hr

import io.r2dbc.postgresql.codec.Json
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.util.UUID

/** Bitácora append-only: solo INSERT y SELECT; no hay UPDATE ni DELETE. */
@Component
class R2dbcHrAuditAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrAuditPort {

    private val json = JsonMapper.builder().build()
    private val mapType = object : TypeReference<Map<String, Any?>>() {}

    override suspend fun record(event: HrAuditEvent) {
        db.sql(
            """INSERT INTO hr_audit_events (id, tenant_id, actor_id, action, entity_type, entity_id, before_state, after_state, occurred_at)
               VALUES (:id, :t, :a, :action, :et, :eid, :before, :after, :at)"""
        ).bind("id", event.id).bind("t", event.tenantId).bind("a", event.actorId).bind("action", event.action)
            .bind("et", event.entityType).bind("eid", event.entityId)
            .bindOrNull("before", event.before?.let { Json.of(json.writeValueAsString(it)) }, Json::class.java)
            .bindOrNull("after", event.after?.let { Json.of(json.writeValueAsString(it)) }, Json::class.java)
            .bind("at", event.occurredAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun find(tenantId: UUID, entityType: String?, entityId: UUID?, from: Instant?, to: Instant?, limit: Int): List<HrAuditEvent> {
        val where = buildList {
            add("tenant_id = :t")
            if (entityType != null) add("entity_type = :et")
            if (entityId != null) add("entity_id = :eid")
            if (from != null) add("occurred_at >= :from")
            if (to != null) add("occurred_at <= :to")
        }.joinToString(" AND ")
        var spec = db.sql("SELECT * FROM hr_audit_events WHERE $where ORDER BY occurred_at DESC, id LIMIT :lim")
            .bind("t", tenantId).bind("lim", limit)
        if (entityType != null) spec = spec.bind("et", entityType)
        if (entityId != null) spec = spec.bind("eid", entityId)
        if (from != null) spec = spec.bind("from", from.toOffset())
        if (to != null) spec = spec.bind("to", to.toOffset())
        return spec.map { r ->
            HrAuditEvent(
                r.uuid("id"), r.uuid("tenant_id"), r.uuid("actor_id"), r.string("action"), r.string("entity_type"),
                r.uuid("entity_id"), r.get("before_state", Json::class.java)?.let { parse(it) },
                r.get("after_state", Json::class.java)?.let { parse(it) }, r.instant("occurred_at"),
            )
        }.flow().toList()
    }

    private fun parse(j: Json): Map<String, Any?> = json.readValue(j.asString(), mapType)
}
