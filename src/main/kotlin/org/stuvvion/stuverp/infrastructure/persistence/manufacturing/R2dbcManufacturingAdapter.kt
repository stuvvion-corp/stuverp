package org.stuvvion.stuverp.infrastructure.persistence.manufacturing

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.manufacturing.*
import org.stuvvion.stuverp.core.port.output.manufacturing.ManufacturingRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Toda consulta filtra por tenant_id (las líneas, por su cabecera ya validada contra el tenant). */
@Component
class R2dbcManufacturingAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : ManufacturingRepositoryPort {
    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.dec(c: String) = get(c, BigDecimal::class.java)!!
    private fun Readable.str(c: String) = get(c, String::class.java)!!
    private fun bomHead(r: Readable) = MfgBom(r.uuid("id"), r.uuid("tenant_id"), r.str("name"), r.uuid("item_id"), r.dec("output_qty"), r.get("active", java.lang.Boolean::class.java)!!.booleanValue(), emptyList())
    private suspend fun full(b: MfgBom) = b.copy(lines = db.sql("SELECT * FROM mfg_bom_lines WHERE bom_id = :b ORDER BY item_id").bind("b", b.id)
        .map { r -> MfgBomLine(r.uuid("item_id"), r.dec("quantity"), r.dec("scrap_pct")) }.flow().toList())
    private fun head(r: Readable) = MfgOrder(r.uuid("id"), r.uuid("tenant_id"), r.get("number", java.lang.Long::class.java)!!.toLong(), r.uuid("bom_id"), r.uuid("item_id"), r.dec("quantity"), r.dec("produced"),
        r.get("due_date", LocalDate::class.java)!!, MfgStatus.valueOf(r.str("status")), r.uuid("created_by"), emptyList())
    private suspend fun full(o: MfgOrder) = o.copy(lines = db.sql("SELECT * FROM mfg_order_lines WHERE order_id = :o ORDER BY item_id").bind("o", o.id)
        .map { r -> MfgOrderLine(r.uuid("item_id"), r.dec("required"), r.dec("consumed")) }.flow().toList())
    private fun report(r: Readable) = MfgReport(r.uuid("id"), r.uuid("tenant_id"), r.uuid("order_id"), r.str("ref"), r.dec("quantity"), r.dec("material_cost"), r.dec("conversion_cost"), r.dec("unit_cost"),
        r.get("report_date", LocalDate::class.java)!!, r.uuid("created_by"))

    override suspend fun insertBom(b: MfgBom): Boolean {
        val n = db.sql("INSERT INTO mfg_boms (id, tenant_id, name, item_id, output_qty, active) VALUES (:id, :t, :n, :i, :q, :a) ON CONFLICT (tenant_id, name) DO NOTHING")
            .bind("id", b.id).bind("t", b.tenantId).bind("n", b.name).bind("i", b.itemId).bind("q", b.outputQty).bind("a", b.active).fetch().awaitRowsUpdated()
        if (n == 0L) return false
        b.lines.forEach { l ->
            db.sql("INSERT INTO mfg_bom_lines (bom_id, item_id, quantity, scrap_pct) VALUES (:b, :i, :q, :s)").bind("b", b.id).bind("i", l.itemId).bind("q", l.quantity).bind("s", l.scrapPct).fetch().awaitRowsUpdated()
        }
        return true
    }
    override suspend fun bom(tenantId: UUID, id: UUID) = db.sql("SELECT * FROM mfg_boms WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::bomHead).awaitOneOrNull()?.let { full(it) }
    override suspend fun boms(tenantId: UUID) = db.sql("SELECT * FROM mfg_boms WHERE tenant_id = :t ORDER BY name LIMIT 500").bind("t", tenantId).map(::bomHead).flow().toList().map { full(it) }
    override suspend fun setBomActive(tenantId: UUID, id: UUID, active: Boolean) =
        db.sql("UPDATE mfg_boms SET active = :a WHERE tenant_id = :t AND id = :id").bind("a", active).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated() > 0

    override suspend fun nextNumber(tenantId: UUID): Long =
        db.sql("INSERT INTO mfg_counters (tenant_id, last_number) VALUES (:t, 1) ON CONFLICT (tenant_id) DO UPDATE SET last_number = mfg_counters.last_number + 1 RETURNING last_number")
            .bind("t", tenantId).map { r -> r.get("last_number", java.lang.Long::class.java)!!.toLong() }.awaitOneOrNull()!!
    override suspend fun insertOrder(o: MfgOrder) {
        db.sql("INSERT INTO mfg_orders (id, tenant_id, number, bom_id, item_id, quantity, due_date, status, created_by) VALUES (:id, :t, :n, :b, :i, :q, :d, :s, :u)")
            .bind("id", o.id).bind("t", o.tenantId).bind("n", o.number).bind("b", o.bomId).bind("i", o.itemId).bind("q", o.quantity).bind("d", o.dueDate).bind("s", o.status.name).bind("u", o.createdBy).fetch().awaitRowsUpdated()
        o.lines.forEach { l -> db.sql("INSERT INTO mfg_order_lines (order_id, item_id, required) VALUES (:o, :i, :r)").bind("o", o.id).bind("i", l.itemId).bind("r", l.required).fetch().awaitRowsUpdated() }
    }
    override suspend fun order(tenantId: UUID, id: UUID, lock: Boolean) =
        db.sql("SELECT * FROM mfg_orders WHERE tenant_id = :t AND id = :id" + if (lock) " FOR UPDATE" else "").bind("t", tenantId).bind("id", id).map(::head).awaitOneOrNull()?.let { full(it) }
    override suspend fun orders(tenantId: UUID, status: MfgStatus?) =
        db.sql("SELECT * FROM mfg_orders WHERE tenant_id = :t AND (CAST(:s AS VARCHAR) IS NULL OR status = :s) ORDER BY number DESC LIMIT 200").bind("t", tenantId)
            .let { if (status == null) it.bindNull("s", String::class.java) else it.bind("s", status.name) }.map(::head).flow().toList().map { full(it) }
    override suspend fun setStatus(tenantId: UUID, id: UUID, status: MfgStatus) {
        db.sql("UPDATE mfg_orders SET status = :s WHERE tenant_id = :t AND id = :id").bind("s", status.name).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
    }
    override suspend fun addProduced(tenantId: UUID, id: UUID, qty: BigDecimal, consumed: Map<UUID, BigDecimal>) {
        db.sql("UPDATE mfg_orders SET produced = produced + :q WHERE tenant_id = :t AND id = :id").bind("q", qty).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
        consumed.forEach { (i, q) -> db.sql("UPDATE mfg_order_lines SET consumed = consumed + :q WHERE order_id = :o AND item_id = :i").bind("q", q).bind("o", id).bind("i", i).fetch().awaitRowsUpdated() }
    }
    override suspend fun report(tenantId: UUID, orderId: UUID, ref: String) =
        db.sql("SELECT * FROM mfg_reports WHERE tenant_id = :t AND order_id = :o AND ref = :r").bind("t", tenantId).bind("o", orderId).bind("r", ref).map(::report).awaitOneOrNull()
    override suspend fun insertReport(r: MfgReport) {
        db.sql("INSERT INTO mfg_reports (id, tenant_id, order_id, ref, quantity, material_cost, conversion_cost, unit_cost, report_date, created_by) VALUES (:id, :t, :o, :r, :q, :m, :c, :u, :d, :by)")
            .bind("id", r.id).bind("t", r.tenantId).bind("o", r.orderId).bind("r", r.ref).bind("q", r.quantity).bind("m", r.materialCost).bind("c", r.conversionCost).bind("u", r.unitCost).bind("d", r.date).bind("by", r.createdBy).fetch().awaitRowsUpdated()
    }
    override suspend fun reports(tenantId: UUID, orderId: UUID) =
        db.sql("SELECT * FROM mfg_reports WHERE tenant_id = :t AND order_id = :o ORDER BY report_date, created_at").bind("t", tenantId).bind("o", orderId).map(::report).flow().toList()
}
