package org.stuvvion.stuverp.infrastructure.persistence.receivables

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.receivables.*
import org.stuvvion.stuverp.core.port.output.receivables.ReceivablesRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Toda consulta filtra por tenant_id; los métodos con lock requieren transacción. */
@Component
class R2dbcReceivablesAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : ReceivablesRepositoryPort {
    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.str(c: String) = get(c, String::class.java)!!
    private fun Readable.dec(c: String) = get(c, BigDecimal::class.java)!!
    private fun Readable.date(c: String) = get(c, LocalDate::class.java)!!
    private fun toCustomer(r: Readable) = Customer(r.uuid("id"), r.uuid("tenant_id"), r.str("id_type"), r.str("identification"), r.str("name"), r.get("email", String::class.java),
        r.get("credit_days", Integer::class.java)!!.toInt(), r.dec("credit_limit"), r.get("active", java.lang.Boolean::class.java)!!.booleanValue())
    private fun toInvoice(r: Readable) = SalesInvoice(r.uuid("id"), r.uuid("tenant_id"), r.uuid("customer_id"), r.str("number"), r.date("issue_date"), r.date("due_date"),
        r.dec("subtotal"), r.dec("tax"), r.dec("paid"), r.str("source"), r.get("source_ref", String::class.java), r.uuid("created_by"))

    override suspend fun insertCustomer(c: Customer) =
        db.sql("INSERT INTO ar_customers (id, tenant_id, id_type, identification, name, email, credit_days, credit_limit, active) VALUES (:id, :t, :ty, :i, :n, :e, :d, :l, :a) ON CONFLICT (tenant_id, identification) DO NOTHING")
            .bind("id", c.id).bind("t", c.tenantId).bind("ty", c.idType).bind("i", c.identification).bind("n", c.name).bind("d", c.creditDays).bind("l", c.creditLimit).bind("a", c.active)
            .let { if (c.email == null) it.bindNull("e", String::class.java) else it.bind("e", c.email) }.fetch().awaitRowsUpdated() > 0
    override suspend fun customers(tenantId: UUID) = db.sql("SELECT * FROM ar_customers WHERE tenant_id = :t ORDER BY name").bind("t", tenantId).map(::toCustomer).flow().toList()
    override suspend fun customer(tenantId: UUID, id: UUID, lock: Boolean) =
        db.sql("SELECT * FROM ar_customers WHERE tenant_id = :t AND id = :id" + if (lock) " FOR UPDATE" else "").bind("t", tenantId).bind("id", id).map(::toCustomer).awaitOneOrNull()

    override suspend fun insertInvoice(i: SalesInvoice) =
        db.sql("""INSERT INTO ar_invoices (id, tenant_id, customer_id, number, issue_date, due_date, subtotal, tax, paid, source, source_ref, created_by)
                  VALUES (:id, :t, :c, :n, :idt, :dd, :s, :tax, 0, :src, :sr, :cb) ON CONFLICT DO NOTHING""")
            .bind("id", i.id).bind("t", i.tenantId).bind("c", i.customerId).bind("n", i.number).bind("idt", i.issueDate).bind("dd", i.dueDate).bind("s", i.subtotal).bind("tax", i.tax)
            .bind("src", i.source).bind("cb", i.createdBy).let { if (i.sourceRef == null) it.bindNull("sr", String::class.java) else it.bind("sr", i.sourceRef) }.fetch().awaitRowsUpdated() > 0
    override suspend fun invoiceBySource(tenantId: UUID, source: String, sourceRef: String) =
        db.sql("SELECT * FROM ar_invoices WHERE tenant_id = :t AND source = :s AND source_ref = :r").bind("t", tenantId).bind("s", source).bind("r", sourceRef).map(::toInvoice).awaitOneOrNull()
    override suspend fun invoice(tenantId: UUID, id: UUID, lock: Boolean) =
        db.sql("SELECT * FROM ar_invoices WHERE tenant_id = :t AND id = :id" + if (lock) " FOR UPDATE" else "").bind("t", tenantId).bind("id", id).map(::toInvoice).awaitOneOrNull()
    override suspend fun invoiceByNumber(tenantId: UUID, customerId: UUID, number: String) =
        db.sql("SELECT * FROM ar_invoices WHERE tenant_id = :t AND customer_id = :c AND number = :n").bind("t", tenantId).bind("c", customerId).bind("n", number).map(::toInvoice).awaitOneOrNull()
    override suspend fun invoices(tenantId: UUID, customerId: UUID?, openOnly: Boolean) =
        db.sql("SELECT * FROM ar_invoices WHERE tenant_id = :t AND (CAST(:c AS UUID) IS NULL OR customer_id = :c) AND (NOT :o OR paid < subtotal + tax) ORDER BY due_date, number LIMIT 1000")
            .bind("t", tenantId).bind("o", openOnly).let { if (customerId == null) it.bindNull("c", UUID::class.java) else it.bind("c", customerId) }.map(::toInvoice).flow().toList()
    override suspend fun invoicesBetween(tenantId: UUID, from: LocalDate, to: LocalDate) =
        db.sql("SELECT * FROM ar_invoices WHERE tenant_id = :t AND issue_date BETWEEN :f AND :to ORDER BY issue_date, number").bind("t", tenantId).bind("f", from).bind("to", to).map(::toInvoice).flow().toList()
    override suspend fun outstandingOf(tenantId: UUID, customerId: UUID): BigDecimal =
        db.sql("SELECT COALESCE(SUM(subtotal + tax - paid), 0) AS s FROM ar_invoices WHERE tenant_id = :t AND customer_id = :c").bind("t", tenantId).bind("c", customerId)
            .map { r -> r.get("s", BigDecimal::class.java)!! }.awaitOneOrNull()!!
    override suspend fun setInvoicePaid(tenantId: UUID, id: UUID, paid: BigDecimal) {
        db.sql("UPDATE ar_invoices SET paid = :p WHERE tenant_id = :t AND id = :id").bind("p", paid).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
    }
    override suspend fun insertReceipt(r: Receipt) {
        db.sql("INSERT INTO ar_receipts (id, tenant_id, invoice_id, amount, receipt_date, reference, created_by) VALUES (:id, :t, :i, :a, :d, :r, :c)")
            .bind("id", r.id).bind("t", r.tenantId).bind("i", r.invoiceId).bind("a", r.amount).bind("d", r.date).bind("c", r.createdBy)
            .let { if (r.reference == null) it.bindNull("r", String::class.java) else it.bind("r", r.reference) }.fetch().awaitRowsUpdated()
    }
}
