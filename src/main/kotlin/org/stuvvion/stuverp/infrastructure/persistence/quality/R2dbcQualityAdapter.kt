package org.stuvvion.stuverp.infrastructure.persistence.quality

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.quality.*
import org.stuvvion.stuverp.core.port.output.quality.QualityRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Toda consulta filtra por tenant_id. */
@Component
class R2dbcQualityAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : QualityRepositoryPort {
    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.text(c: String) = get(c, String::class.java)!!
    private fun Readable.flag(c: String) = get(c, java.lang.Boolean::class.java)!!.booleanValue()
    private fun <T : Any> DatabaseClient.GenericExecuteSpec.bindOrNull(name: String, value: T?, type: Class<T>) =
        if (value == null) bindNull(name, type) else bind(name, value)

    private fun toNc(r: Readable) = NonConformity(r.uuid("id"), r.uuid("tenant_id"), r.uuid("inspection_id"), r.uuid("item_id"), r.get("lot_id", UUID::class.java),
        r.text("description"), NonConformityStatus.valueOf(r.text("status")), r.get("corrective_action", String::class.java), r.uuid("created_by"), r.get("closed_by", UUID::class.java))

    override suspend fun insertInspection(i: Inspection) {
        db.sql("INSERT INTO qa_inspections (id, tenant_id, item_id, lot_id, reference, quantity, inspected_on, passed, inspected_by) VALUES (:id, :t, :i, :l, :r, :q, :d, :p, :u)")
            .bind("id", i.id).bind("t", i.tenantId).bind("i", i.itemId).bind("r", i.reference).bind("q", i.quantity).bind("d", i.date).bind("p", i.passed).bind("u", i.inspectedBy)
            .bindOrNull("l", i.lotId, UUID::class.java).fetch().awaitRowsUpdated()
        i.checks.forEachIndexed { n, c ->
            db.sql("INSERT INTO qa_checks (tenant_id, inspection_id, line_no, name, passed, note) VALUES (:t, :i, :n, :c, :p, :o)")
                .bind("t", i.tenantId).bind("i", i.id).bind("n", n + 1).bind("c", c.name.trim()).bind("p", c.passed).bindOrNull("o", c.note, String::class.java)
                .fetch().awaitRowsUpdated()
        }
    }

    override suspend fun inspections(tenantId: UUID): List<Inspection> =
        db.sql("SELECT * FROM qa_inspections WHERE tenant_id = :t ORDER BY inspected_on DESC, id LIMIT 200").bind("t", tenantId).map { r ->
            Inspection(r.uuid("id"), r.uuid("tenant_id"), r.uuid("item_id"), r.get("lot_id", UUID::class.java), r.text("reference"), r.get("quantity", BigDecimal::class.java)!!,
                r.get("inspected_on", LocalDate::class.java)!!, r.flag("passed"), r.uuid("inspected_by"), emptyList())
        }.flow().toList().map { i ->
            i.copy(checks = db.sql("SELECT * FROM qa_checks WHERE tenant_id = :t AND inspection_id = :i ORDER BY line_no").bind("t", tenantId).bind("i", i.id)
                .map { r -> Check(r.text("name"), r.flag("passed"), r.get("note", String::class.java)) }.flow().toList())
        }

    override suspend fun insert(n: NonConformity) {
        db.sql("INSERT INTO qa_nonconformities (id, tenant_id, inspection_id, item_id, lot_id, description, status, created_by) VALUES (:id, :t, :n, :i, :l, :d, :s, :u)")
            .bind("id", n.id).bind("t", n.tenantId).bind("n", n.inspectionId).bind("i", n.itemId).bind("d", n.description).bind("s", n.status.name).bind("u", n.createdBy)
            .bindOrNull("l", n.lotId, UUID::class.java).fetch().awaitRowsUpdated()
    }

    override suspend fun nonConformities(tenantId: UUID): List<NonConformity> =
        db.sql("SELECT * FROM qa_nonconformities WHERE tenant_id = :t ORDER BY status DESC, id LIMIT 500").bind("t", tenantId).map(::toNc).flow().toList()

    override suspend fun nonConformity(tenantId: UUID, id: UUID): NonConformity? =
        db.sql("SELECT * FROM qa_nonconformities WHERE tenant_id = :t AND id = :id FOR UPDATE").bind("t", tenantId).bind("id", id).map(::toNc).awaitOneOrNull()

    override suspend fun update(n: NonConformity) {
        db.sql("UPDATE qa_nonconformities SET status = :s, corrective_action = :a, closed_by = :c WHERE tenant_id = :t AND id = :id")
            .bind("s", n.status.name).bind("t", n.tenantId).bind("id", n.id).bindOrNull("a", n.correctiveAction, String::class.java)
            .bindOrNull("c", n.closedBy, UUID::class.java).fetch().awaitRowsUpdated()
    }

    override suspend fun hasOpen(tenantId: UUID, lotId: UUID, except: UUID): Boolean =
        db.sql("SELECT count(*) AS n FROM qa_nonconformities WHERE tenant_id = :t AND lot_id = :l AND status = 'OPEN' AND id <> :x")
            .bind("t", tenantId).bind("l", lotId).bind("x", except).map { r -> r.get("n", java.lang.Long::class.java)!!.toLong() }.awaitOneOrNull()!! > 0
}
