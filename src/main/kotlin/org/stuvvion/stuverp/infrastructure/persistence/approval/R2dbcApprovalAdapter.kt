package org.stuvvion.stuverp.infrastructure.persistence.approval

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.approval.*
import org.stuvvion.stuverp.core.port.output.approval.ApprovalRepositoryPort
import java.math.BigDecimal
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** Toda consulta filtra por tenant_id (los pasos, por la solicitud que ya se validó contra el tenant). */
@Component
class R2dbcApprovalAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : ApprovalRepositoryPort {
    private fun toRule(r: Readable) = ApprovalRule(r.get("id", UUID::class.java)!!, r.get("tenant_id", UUID::class.java)!!, r.get("document_type", String::class.java)!!,
        r.get("step", Integer::class.java)!!.toInt(), r.get("min_amount", BigDecimal::class.java)!!, r.get("approver_role", String::class.java)!!)
    private fun toReq(r: Readable, steps: List<ApprovalStep>) = ApprovalRequest(r.get("id", UUID::class.java)!!, r.get("tenant_id", UUID::class.java)!!, r.get("document_type", String::class.java)!!,
        r.get("document_id", UUID::class.java)!!, r.get("amount", BigDecimal::class.java)!!, r.get("description", String::class.java)!!, ApprovalStatus.valueOf(r.get("status", String::class.java)!!),
        r.get("requested_by", UUID::class.java)!!, r.get("created_at", OffsetDateTime::class.java)!!.toInstant(), steps)
    private suspend fun steps(requestId: UUID) = db.sql("SELECT * FROM wf_request_steps WHERE request_id = :r ORDER BY step").bind("r", requestId).map { r ->
        ApprovalStep(r.get("step", Integer::class.java)!!.toInt(), r.get("approver_role", String::class.java)!!, Decision.valueOf(r.get("decision", String::class.java)!!),
            r.get("decided_by", UUID::class.java), r.get("comment", String::class.java), r.get("decided_at", OffsetDateTime::class.java)?.toInstant()) }.flow().toList()
    private suspend fun load(sql: String, bind: (DatabaseClient.GenericExecuteSpec) -> DatabaseClient.GenericExecuteSpec): List<ApprovalRequest> {
        val heads = bind(db.sql(sql)).map { r -> toReq(r, emptyList()) }.flow().toList()
        return heads.map { it.copy(steps = steps(it.id)) }
    }

    override suspend fun upsertRule(r: ApprovalRule) {
        db.sql("INSERT INTO wf_rules (id, tenant_id, document_type, step, min_amount, approver_role) VALUES (:id, :t, :d, :s, :m, :r) " +
            "ON CONFLICT (tenant_id, document_type, step) DO UPDATE SET min_amount = EXCLUDED.min_amount, approver_role = EXCLUDED.approver_role")
            .bind("id", r.id).bind("t", r.tenantId).bind("d", r.documentType).bind("s", r.step).bind("m", r.minAmount).bind("r", r.approverRole).fetch().awaitRowsUpdated()
    }
    override suspend fun rules(tenantId: UUID, documentType: String?) =
        db.sql("SELECT * FROM wf_rules WHERE tenant_id = :t AND (CAST(:d AS VARCHAR) IS NULL OR document_type = :d) ORDER BY document_type, step").bind("t", tenantId)
            .let { if (documentType == null) it.bindNull("d", String::class.java) else it.bind("d", documentType) }.map(::toRule).flow().toList()
    override suspend fun deleteRule(tenantId: UUID, id: UUID) =
        db.sql("DELETE FROM wf_rules WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated() > 0

    override suspend fun insertRequest(r: ApprovalRequest): Boolean {
        val n = db.sql("INSERT INTO wf_requests (id, tenant_id, document_type, document_id, amount, description, status, requested_by, created_at) VALUES (:id, :t, :d, :doc, :a, :ds, :st, :rb, :ca) ON CONFLICT DO NOTHING")
            .bind("id", r.id).bind("t", r.tenantId).bind("d", r.documentType).bind("doc", r.documentId).bind("a", r.amount).bind("ds", r.description).bind("st", r.status.name)
            .bind("rb", r.requestedBy).bind("ca", OffsetDateTime.ofInstant(r.createdAt, ZoneOffset.UTC)).fetch().awaitRowsUpdated()
        if (n == 0L) return false
        r.steps.forEach { s -> db.sql("INSERT INTO wf_request_steps (request_id, step, approver_role, decision) VALUES (:r, :s, :ro, 'PENDING')").bind("r", r.id).bind("s", s.step).bind("ro", s.approverRole).fetch().awaitRowsUpdated() }
        return true
    }
    override suspend fun request(tenantId: UUID, id: UUID, lock: Boolean) =
        load("SELECT * FROM wf_requests WHERE tenant_id = :t AND id = :id" + if (lock) " FOR UPDATE" else "") { it.bind("t", tenantId).bind("id", id) }.firstOrNull()
    override suspend fun requests(tenantId: UUID, status: ApprovalStatus?, documentType: String?, limit: Int) =
        load("SELECT * FROM wf_requests WHERE tenant_id = :t AND (CAST(:s AS VARCHAR) IS NULL OR status = :s) AND (CAST(:d AS VARCHAR) IS NULL OR document_type = :d) ORDER BY created_at DESC LIMIT :l") { q ->
            q.bind("t", tenantId).bind("l", limit)
                .let { if (status == null) it.bindNull("s", String::class.java) else it.bind("s", status.name) }
                .let { if (documentType == null) it.bindNull("d", String::class.java) else it.bind("d", documentType) } }
    override suspend fun latestFor(tenantId: UUID, documentType: String, documentId: UUID) =
        load("SELECT * FROM wf_requests WHERE tenant_id = :t AND document_type = :d AND document_id = :doc ORDER BY created_at DESC LIMIT 1") { it.bind("t", tenantId).bind("d", documentType).bind("doc", documentId) }.firstOrNull()
    override suspend fun decideStep(requestId: UUID, step: Int, by: UUID, decision: Decision, comment: String?, at: Instant) {
        db.sql("UPDATE wf_request_steps SET decision = :d, decided_by = :by, comment = :c, decided_at = :at WHERE request_id = :r AND step = :s AND decision = 'PENDING'")
            .bind("d", decision.name).bind("by", by).bind("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC)).bind("r", requestId).bind("s", step)
            .let { if (comment == null) it.bindNull("c", String::class.java) else it.bind("c", comment) }.fetch().awaitRowsUpdated()
    }
    override suspend fun setStatus(tenantId: UUID, id: UUID, status: ApprovalStatus) {
        db.sql("UPDATE wf_requests SET status = :s WHERE tenant_id = :t AND id = :id").bind("s", status.name).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
    }
}
