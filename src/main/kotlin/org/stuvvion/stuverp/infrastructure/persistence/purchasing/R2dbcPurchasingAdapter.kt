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
import org.stuvvion.stuverp.core.port.output.purchasing.PurchasingRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Toda consulta filtra por tenant_id; los métodos con lock requieren transacción. */
@Component
class R2dbcPurchasingAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : PurchasingRepositoryPort {
    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.str(c: String) = get(c, String::class.java)!!
    private fun Readable.dec(c: String) = get(c, BigDecimal::class.java)!!
    private fun Readable.date(c: String) = get(c, LocalDate::class.java)!!
    private fun toSupplier(r: Readable) = Supplier(r.uuid("id"), r.uuid("tenant_id"), r.str("ruc"), r.str("name"), r.get("email", String::class.java), r.get("payment_days", Integer::class.java)!!.toInt(), r.get("active", java.lang.Boolean::class.java)!!.booleanValue())
    private data class OrderRow(val id: UUID, val tenantId: UUID, val number: Long, val supplierId: UUID, val date: LocalDate, val status: PoStatus, val createdBy: UUID, val approvedBy: UUID?, val billed: BigDecimal)
    private fun toOrderRow(r: Readable) = OrderRow(r.uuid("id"), r.uuid("tenant_id"), r.get("number", java.lang.Long::class.java)!!.toLong(), r.uuid("supplier_id"), r.date("order_date"),
        PoStatus.valueOf(r.str("status")), r.uuid("created_by"), r.get("approved_by", UUID::class.java), r.dec("billed_subtotal"))
    private fun toBill(r: Readable) = SupplierBill(r.uuid("id"), r.uuid("tenant_id"), r.uuid("supplier_id"), r.get("order_id", UUID::class.java), r.str("number"), r.date("bill_date"), r.date("due_date"),
        r.dec("subtotal"), r.dec("tax"), r.dec("paid"), r.uuid("created_by"))

    override suspend fun insertSupplier(s: Supplier) =
        db.sql("INSERT INTO pur_suppliers (id, tenant_id, ruc, name, email, payment_days, active) VALUES (:id, :t, :r, :n, :e, :d, :a) ON CONFLICT (tenant_id, ruc) DO NOTHING")
            .bind("id", s.id).bind("t", s.tenantId).bind("r", s.ruc).bind("n", s.name).bind("d", s.paymentDays).bind("a", s.active)
            .let { if (s.email == null) it.bindNull("e", String::class.java) else it.bind("e", s.email) }.fetch().awaitRowsUpdated() > 0
    override suspend fun suppliers(tenantId: UUID) = db.sql("SELECT * FROM pur_suppliers WHERE tenant_id = :t ORDER BY name").bind("t", tenantId).map(::toSupplier).flow().toList()
    override suspend fun supplier(tenantId: UUID, id: UUID) = db.sql("SELECT * FROM pur_suppliers WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toSupplier).awaitOneOrNull()

    override suspend fun nextOrderNumber(tenantId: UUID): Long =
        db.sql("INSERT INTO pur_counters (tenant_id, last_number) VALUES (:t, 1) ON CONFLICT (tenant_id) DO UPDATE SET last_number = pur_counters.last_number + 1 RETURNING last_number")
            .bind("t", tenantId).map { r -> r.get("last_number", java.lang.Long::class.java)!!.toLong() }.awaitOneOrNull()!!

    override suspend fun insertOrder(po: PurchaseOrder) {
        db.sql("INSERT INTO pur_orders (id, tenant_id, number, supplier_id, order_date, status, created_by, billed_subtotal) VALUES (:id, :t, :n, :s, :d, :st, :c, 0)")
            .bind("id", po.id).bind("t", po.tenantId).bind("n", po.number).bind("s", po.supplierId).bind("d", po.date).bind("st", po.status.name).bind("c", po.createdBy).fetch().awaitRowsUpdated()
        po.lines.forEach { l ->
            db.sql("INSERT INTO pur_order_lines (order_id, line_no, item_id, quantity, unit_cost, received_qty) VALUES (:o, :n, :i, :q, :c, 0)")
                .bind("o", po.id).bind("n", l.lineNo).bind("i", l.itemId).bind("q", l.quantity).bind("c", l.unitCost).fetch().awaitRowsUpdated()
        }
    }
    private suspend fun lines(orderId: UUID) = db.sql("SELECT * FROM pur_order_lines WHERE order_id = :o ORDER BY line_no").bind("o", orderId)
        .map { r -> PoLine(r.get("line_no", Integer::class.java)!!.toInt(), r.uuid("item_id"), r.dec("quantity"), r.dec("unit_cost"), r.dec("received_qty")) }.flow().toList()
    private suspend fun full(o: OrderRow) = PurchaseOrder(o.id, o.tenantId, o.number, o.supplierId, o.date, o.status, o.createdBy, o.approvedBy, o.billed, lines(o.id))

    override suspend fun order(tenantId: UUID, id: UUID, lock: Boolean): PurchaseOrder? =
        db.sql("SELECT * FROM pur_orders WHERE tenant_id = :t AND id = :id" + if (lock) " FOR UPDATE" else "").bind("t", tenantId).bind("id", id).map(::toOrderRow).awaitOneOrNull()?.let { full(it) }
    override suspend fun orders(tenantId: UUID, status: PoStatus?): List<PurchaseOrder> =
        db.sql("SELECT * FROM pur_orders WHERE tenant_id = :t AND (CAST(:s AS VARCHAR) IS NULL OR status = :s) ORDER BY number DESC LIMIT 500").bind("t", tenantId)
            .let { if (status == null) it.bindNull("s", String::class.java) else it.bind("s", status.name) }.map(::toOrderRow).flow().toList().map { full(it) }
    override suspend fun setOrderStatus(tenantId: UUID, id: UUID, status: PoStatus, approvedBy: UUID?) {
        db.sql("UPDATE pur_orders SET status = :s, approved_by = :a WHERE tenant_id = :t AND id = :id").bind("s", status.name).bind("t", tenantId).bind("id", id)
            .let { if (approvedBy == null) it.bindNull("a", UUID::class.java) else it.bind("a", approvedBy) }.fetch().awaitRowsUpdated()
    }
    override suspend fun addReceived(orderId: UUID, lineNo: Int, qty: BigDecimal) {
        db.sql("UPDATE pur_order_lines SET received_qty = received_qty + :q WHERE order_id = :o AND line_no = :n").bind("q", qty).bind("o", orderId).bind("n", lineNo).fetch().awaitRowsUpdated()
    }
    override suspend fun addBilled(orderId: UUID, subtotal: BigDecimal) {
        db.sql("UPDATE pur_orders SET billed_subtotal = billed_subtotal + :s WHERE id = :o").bind("s", subtotal).bind("o", orderId).fetch().awaitRowsUpdated()
    }
    override suspend fun registerReceipt(tenantId: UUID, orderId: UUID, ref: String) =
        db.sql("INSERT INTO pur_receipts (id, tenant_id, order_id, ref) VALUES (:id, :t, :o, :r) ON CONFLICT (tenant_id, order_id, ref) DO NOTHING")
            .bind("id", UUID.randomUUID()).bind("t", tenantId).bind("o", orderId).bind("r", ref).fetch().awaitRowsUpdated() > 0

    override suspend fun lockOrderCreation(tenantId: UUID) {
        db.sql("INSERT INTO pur_counters (tenant_id, last_number) VALUES (:t, 0) ON CONFLICT (tenant_id) DO UPDATE SET last_number = pur_counters.last_number").bind("t", tenantId).fetch().awaitRowsUpdated()
    }
    override suspend fun pendingByItem(tenantId: UUID) =
        db.sql("""SELECT l.item_id, SUM(l.quantity - l.received_qty) AS q FROM pur_order_lines l JOIN pur_orders o ON o.id = l.order_id
                  WHERE o.tenant_id = :t AND o.status IN ('DRAFT','APPROVED','PARTIAL') GROUP BY l.item_id""").bind("t", tenantId).map { r -> r.uuid("item_id") to r.dec("q") }.flow().toList().toMap()
    override suspend fun lastPurchaseByItem(tenantId: UUID) =
        db.sql("""SELECT DISTINCT ON (l.item_id) l.item_id, o.supplier_id, l.unit_cost FROM pur_order_lines l JOIN pur_orders o ON o.id = l.order_id JOIN pur_suppliers s ON s.id = o.supplier_id
                  WHERE o.tenant_id = :t AND o.status <> 'CANCELLED' AND s.active ORDER BY l.item_id, o.number DESC""").bind("t", tenantId)
            .map { r -> r.uuid("item_id") to (r.uuid("supplier_id") to r.dec("unit_cost")) }.flow().toList().toMap()

    override suspend fun insertBill(b: SupplierBill) =
        db.sql("""INSERT INTO pur_bills (id, tenant_id, supplier_id, order_id, number, bill_date, due_date, subtotal, tax, paid, created_by)
                  VALUES (:id, :t, :s, :o, :n, :bd, :dd, :sub, :tax, 0, :c) ON CONFLICT (tenant_id, supplier_id, number) DO NOTHING""")
            .bind("id", b.id).bind("t", b.tenantId).bind("s", b.supplierId).bind("n", b.number).bind("bd", b.billDate).bind("dd", b.dueDate).bind("sub", b.subtotal).bind("tax", b.tax).bind("c", b.createdBy)
            .let { if (b.orderId == null) it.bindNull("o", UUID::class.java) else it.bind("o", b.orderId) }.fetch().awaitRowsUpdated() > 0
    override suspend fun bill(tenantId: UUID, id: UUID, lock: Boolean) =
        db.sql("SELECT * FROM pur_bills WHERE tenant_id = :t AND id = :id" + if (lock) " FOR UPDATE" else "").bind("t", tenantId).bind("id", id).map(::toBill).awaitOneOrNull()
    override suspend fun billByNumber(tenantId: UUID, supplierId: UUID, number: String) =
        db.sql("SELECT * FROM pur_bills WHERE tenant_id = :t AND supplier_id = :s AND number = :n").bind("t", tenantId).bind("s", supplierId).bind("n", number).map(::toBill).awaitOneOrNull()
    override suspend fun bills(tenantId: UUID, openOnly: Boolean) =
        db.sql("SELECT * FROM pur_bills WHERE tenant_id = :t AND (NOT :o OR paid < subtotal + tax) ORDER BY due_date, number LIMIT 1000").bind("t", tenantId).bind("o", openOnly).map(::toBill).flow().toList()
    override suspend fun billsBetween(tenantId: UUID, from: LocalDate, to: LocalDate) =
        db.sql("SELECT * FROM pur_bills WHERE tenant_id = :t AND bill_date BETWEEN :f AND :to ORDER BY bill_date, number").bind("t", tenantId).bind("f", from).bind("to", to).map(::toBill).flow().toList()
    override suspend fun setBillPaid(tenantId: UUID, id: UUID, paid: BigDecimal) {
        db.sql("UPDATE pur_bills SET paid = :p WHERE tenant_id = :t AND id = :id").bind("p", paid).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
    }
    override suspend fun insertPayment(p: SupplierPayment) {
        db.sql("INSERT INTO pur_payments (id, tenant_id, bill_id, amount, pay_date, reference, created_by) VALUES (:id, :t, :b, :a, :d, :r, :c)")
            .bind("id", p.id).bind("t", p.tenantId).bind("b", p.billId).bind("a", p.amount).bind("d", p.date).bind("c", p.createdBy)
            .let { if (p.reference == null) it.bindNull("r", String::class.java) else it.bind("r", p.reference) }.fetch().awaitRowsUpdated()
    }
}
