package org.stuvvion.stuverp.infrastructure.persistence.sales

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.sales.*
import org.stuvvion.stuverp.core.port.output.sales.SalesOrderRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Toda consulta filtra por tenant_id (las líneas, por el pedido ya validado contra el tenant). */
@Component
class R2dbcSalesOrderAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : SalesOrderRepositoryPort {
    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.dec(c: String) = get(c, BigDecimal::class.java)!!
    private fun head(r: Readable) = SalesOrder(r.uuid("id"), r.uuid("tenant_id"), r.get("number", java.lang.Long::class.java)!!.toLong(), r.uuid("customer_id"), r.get("order_date", LocalDate::class.java)!!,
        r.get("valid_until", LocalDate::class.java)!!, SoStatus.valueOf(r.get("status", String::class.java)!!), r.uuid("created_by"), r.get("invoice_id", UUID::class.java), emptyList())
    private suspend fun full(o: SalesOrder) = o.copy(lines = db.sql("SELECT * FROM so_lines WHERE order_id = :o ORDER BY line_no").bind("o", o.id)
        .map { r -> SoLine(r.get("line_no", Integer::class.java)!!.toInt(), r.uuid("item_id"), r.dec("quantity"), r.dec("unit_price"), r.dec("discount_pct"), r.dec("vat_rate"), r.dec("delivered_qty")) }.flow().toList())

    override suspend fun nextNumber(tenantId: UUID): Long =
        db.sql("INSERT INTO so_counters (tenant_id, last_number) VALUES (:t, 1) ON CONFLICT (tenant_id) DO UPDATE SET last_number = so_counters.last_number + 1 RETURNING last_number")
            .bind("t", tenantId).map { r -> r.get("last_number", java.lang.Long::class.java)!!.toLong() }.awaitOneOrNull()!!
    override suspend fun insert(o: SalesOrder) {
        db.sql("INSERT INTO so_orders (id, tenant_id, number, customer_id, order_date, valid_until, status, created_by) VALUES (:id, :t, :n, :c, :d, :v, :s, :u)")
            .bind("id", o.id).bind("t", o.tenantId).bind("n", o.number).bind("c", o.customerId).bind("d", o.date).bind("v", o.validUntil).bind("s", o.status.name).bind("u", o.createdBy).fetch().awaitRowsUpdated()
        o.lines.forEach { l ->
            db.sql("INSERT INTO so_lines (order_id, line_no, item_id, quantity, unit_price, discount_pct, vat_rate) VALUES (:o, :n, :i, :q, :p, :d, :v)")
                .bind("o", o.id).bind("n", l.lineNo).bind("i", l.itemId).bind("q", l.quantity).bind("p", l.unitPrice).bind("d", l.discountPct).bind("v", l.vatRate).fetch().awaitRowsUpdated()
        }
    }
    override suspend fun order(tenantId: UUID, id: UUID, lock: Boolean) =
        db.sql("SELECT * FROM so_orders WHERE tenant_id = :t AND id = :id" + if (lock) " FOR UPDATE" else "").bind("t", tenantId).bind("id", id).map(::head).awaitOneOrNull()?.let { full(it) }
    override suspend fun orders(tenantId: UUID, status: SoStatus?) =
        db.sql("SELECT * FROM so_orders WHERE tenant_id = :t AND (CAST(:s AS VARCHAR) IS NULL OR status = :s) ORDER BY number DESC LIMIT 200").bind("t", tenantId)
            .let { if (status == null) it.bindNull("s", String::class.java) else it.bind("s", status.name) }.map(::head).flow().toList().map { full(it) }
    override suspend fun setStatus(tenantId: UUID, id: UUID, status: SoStatus) {
        db.sql("UPDATE so_orders SET status = :s WHERE tenant_id = :t AND id = :id").bind("s", status.name).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
    }
    override suspend fun setInvoice(tenantId: UUID, id: UUID, invoiceId: UUID) {
        db.sql("UPDATE so_orders SET invoice_id = :i WHERE tenant_id = :t AND id = :id").bind("i", invoiceId).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
    }
    override suspend fun addDelivered(orderId: UUID, lineNo: Int, qty: BigDecimal) {
        db.sql("UPDATE so_lines SET delivered_qty = delivered_qty + :q WHERE order_id = :o AND line_no = :n").bind("q", qty).bind("o", orderId).bind("n", lineNo).fetch().awaitRowsUpdated()
    }
    override suspend fun registerDelivery(tenantId: UUID, orderId: UUID, ref: String) =
        db.sql("INSERT INTO so_deliveries (id, tenant_id, order_id, ref) VALUES (:id, :t, :o, :r) ON CONFLICT (tenant_id, order_id, ref) DO NOTHING")
            .bind("id", UUID.randomUUID()).bind("t", tenantId).bind("o", orderId).bind("r", ref).fetch().awaitRowsUpdated() > 0
    override suspend fun committed(tenantId: UUID, exceptOrder: UUID) =
        db.sql("""SELECT l.item_id, SUM(l.quantity - l.delivered_qty) AS q FROM so_lines l JOIN so_orders o ON o.id = l.order_id
                  WHERE o.tenant_id = :t AND o.id <> :x AND o.status IN ('CONFIRMED','PARTIAL') GROUP BY l.item_id""")
            .bind("t", tenantId).bind("x", exceptOrder).map { r -> r.uuid("item_id") to r.dec("q") }.flow().toList().toMap()
}
