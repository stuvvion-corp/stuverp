package org.stuvvion.stuverp.infrastructure.persistence.purchasing

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.purchasing.*
import org.stuvvion.stuverp.core.port.output.purchasing.RequisitionRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Toda consulta filtra por tenant_id. */
@Component
class R2dbcRequisitionAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : RequisitionRepositoryPort {
    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.int(c: String) = get(c, Integer::class.java)!!.toInt()

    override suspend fun nextNumber(tenantId: UUID): Long =
        db.sql("INSERT INTO pur_requisition_counters (tenant_id, last_number) VALUES (:t, 1) ON CONFLICT (tenant_id) DO UPDATE SET last_number = pur_requisition_counters.last_number + 1 RETURNING last_number")
            .bind("t", tenantId).map { r -> r.get("last_number", java.lang.Long::class.java)!!.toLong() }.awaitOneOrNull()!!

    override suspend fun itemsExist(tenantId: UUID, itemIds: Set<UUID>) =
        db.sql("SELECT count(*) AS n FROM inv_items WHERE tenant_id = :t AND active AND id IN (:ids)").bind("t", tenantId).bind("ids", itemIds.toList())
            .map { r -> r.get("n", java.lang.Long::class.java)!!.toLong() }.awaitOneOrNull() == itemIds.size.toLong()

    override suspend fun insert(r: Requisition) {
        db.sql("INSERT INTO pur_requisitions (id, tenant_id, number, reason, needed_by, status, created_by) VALUES (:id, :t, :n, :r, :d, :s, :c)")
            .bind("id", r.id).bind("t", r.tenantId).bind("n", r.number).bind("r", r.reason).bind("s", r.status.name).bind("c", r.createdBy)
            .let { if (r.neededBy == null) it.bindNull("d", LocalDate::class.java) else it.bind("d", r.neededBy) }.fetch().awaitRowsUpdated()
        r.lines.forEach { l ->
            db.sql("INSERT INTO pur_requisition_lines (tenant_id, requisition_id, line_no, item_id, quantity) VALUES (:t, :r, :n, :i, :q)")
                .bind("t", r.tenantId).bind("r", r.id).bind("n", l.lineNo).bind("i", l.itemId).bind("q", l.quantity).fetch().awaitRowsUpdated()
        }
    }

    private data class Head(val r: Requisition)
    private fun head(r: Readable) = Head(Requisition(r.uuid("id"), r.uuid("tenant_id"), r.get("number", java.lang.Long::class.java)!!.toLong(), r.get("reason", String::class.java)!!,
        r.get("needed_by", LocalDate::class.java), RequisitionStatus.valueOf(r.get("status", String::class.java)!!), r.uuid("created_by"),
        r.get("decided_by", UUID::class.java), r.get("order_id", UUID::class.java), r.get("award_reason", String::class.java), emptyList()))

    private suspend fun full(h: Head) = h.r.copy(lines = db.sql("SELECT * FROM pur_requisition_lines WHERE tenant_id = :t AND requisition_id = :r ORDER BY line_no")
        .bind("t", h.r.tenantId).bind("r", h.r.id).map { r -> RequisitionLine(r.int("line_no"), r.uuid("item_id"), r.get("quantity", BigDecimal::class.java)!!) }.flow().toList())

    override suspend fun find(tenantId: UUID, id: UUID, lock: Boolean): Requisition? =
        db.sql("SELECT * FROM pur_requisitions WHERE tenant_id = :t AND id = :id" + if (lock) " FOR UPDATE" else "").bind("t", tenantId).bind("id", id)
            .map(::head).awaitOneOrNull()?.let { full(it) }

    override suspend fun list(tenantId: UUID): List<Requisition> =
        db.sql("SELECT * FROM pur_requisitions WHERE tenant_id = :t ORDER BY number DESC LIMIT 200").bind("t", tenantId).map(::head).flow().toList().map { full(it) }

    override suspend fun update(r: Requisition) {
        var q = db.sql("UPDATE pur_requisitions SET status = :s, decided_by = :d, order_id = :o, award_reason = :w WHERE tenant_id = :t AND id = :id")
            .bind("s", r.status.name).bind("t", r.tenantId).bind("id", r.id)
        q = if (r.decidedBy == null) q.bindNull("d", UUID::class.java) else q.bind("d", r.decidedBy)
        q = if (r.orderId == null) q.bindNull("o", UUID::class.java) else q.bind("o", r.orderId)
        q = if (r.awardReason == null) q.bindNull("w", String::class.java) else q.bind("w", r.awardReason)
        q.fetch().awaitRowsUpdated()
    }

    override suspend fun insertQuote(tenantId: UUID, q: SupplierQuote): Boolean {
        val inserted = db.sql("INSERT INTO pur_quotes (id, tenant_id, requisition_id, supplier_id, reference, delivery_days, valid_until) VALUES (:id, :t, :r, :s, :f, :d, :v) ON CONFLICT (requisition_id, supplier_id) DO NOTHING")
            .bind("id", q.id).bind("t", tenantId).bind("r", q.requisitionId).bind("s", q.supplierId).bind("f", q.reference).bind("d", q.deliveryDays).bind("v", q.validUntil)
            .fetch().awaitRowsUpdated() > 0
        if (inserted) q.lines.forEach { l ->
            db.sql("INSERT INTO pur_quote_lines (tenant_id, quote_id, line_no, unit_cost) VALUES (:t, :q, :n, :c)")
                .bind("t", tenantId).bind("q", q.id).bind("n", l.lineNo).bind("c", l.unitCost).fetch().awaitRowsUpdated()
        }
        return inserted
    }

    override suspend fun quotes(tenantId: UUID, requisitionId: UUID): List<SupplierQuote> =
        db.sql("SELECT * FROM pur_quotes WHERE tenant_id = :t AND requisition_id = :r ORDER BY reference").bind("t", tenantId).bind("r", requisitionId)
            .map { r -> SupplierQuote(r.uuid("id"), r.uuid("requisition_id"), r.uuid("supplier_id"), r.get("reference", String::class.java)!!, r.int("delivery_days"), r.get("valid_until", LocalDate::class.java)!!, emptyList()) }
            .flow().toList().map { q ->
                q.copy(lines = db.sql("SELECT * FROM pur_quote_lines WHERE tenant_id = :t AND quote_id = :q ORDER BY line_no").bind("t", tenantId).bind("q", q.id)
                    .map { r -> QuoteLine(r.int("line_no"), r.get("unit_cost", BigDecimal::class.java)!!) }.flow().toList())
            }
}
