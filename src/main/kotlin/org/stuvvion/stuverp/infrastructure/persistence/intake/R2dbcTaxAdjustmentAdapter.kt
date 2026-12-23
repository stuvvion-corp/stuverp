package org.stuvvion.stuverp.infrastructure.persistence.intake

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.intake.AdjustmentKind
import org.stuvvion.stuverp.core.model.intake.TaxAdjustment
import org.stuvvion.stuverp.core.port.output.intake.TaxAdjustmentRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Toda consulta filtra por tenant_id. */
@Component
class R2dbcTaxAdjustmentAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : TaxAdjustmentRepositoryPort {
    private fun toAdj(r: Readable) = TaxAdjustment(r.get("id", UUID::class.java)!!, r.get("tenant_id", UUID::class.java)!!, AdjustmentKind.valueOf(r.get("kind", String::class.java)!!),
        r.get("ar_invoice_id", UUID::class.java), r.get("ap_bill_id", UUID::class.java), r.get("invoice_number", String::class.java)!!, r.get("number", String::class.java)!!,
        r.get("access_key", String::class.java)!!, r.get("doc_date", LocalDate::class.java)!!, r.get("amount", BigDecimal::class.java)!!, r.get("vat", BigDecimal::class.java)!!, r.get("created_by", UUID::class.java)!!)

    override suspend fun insert(a: TaxAdjustment) =
        db.sql("""INSERT INTO tax_adjustments (id, tenant_id, kind, ar_invoice_id, ap_bill_id, invoice_number, number, access_key, doc_date, amount, vat, created_by)
                  VALUES (:id, :t, :k, :ar, :ap, :i, :n, :key, :d, :a, :v, :c) ON CONFLICT (tenant_id, access_key, invoice_number) DO NOTHING""")
            .bind("id", a.id).bind("t", a.tenantId).bind("k", a.kind.name).bind("i", a.invoiceNumber).bind("n", a.number).bind("key", a.accessKey).bind("d", a.date)
            .bind("a", a.amount).bind("v", a.vat).bind("c", a.createdBy)
            .let { if (a.arInvoiceId == null) it.bindNull("ar", UUID::class.java) else it.bind("ar", a.arInvoiceId) }
            .let { if (a.apBillId == null) it.bindNull("ap", UUID::class.java) else it.bind("ap", a.apBillId) }.fetch().awaitRowsUpdated() > 0
    override suspend fun byAccessKey(tenantId: UUID, accessKey: String) =
        db.sql("SELECT * FROM tax_adjustments WHERE tenant_id = :t AND access_key = :k ORDER BY invoice_number").bind("t", tenantId).bind("k", accessKey).map(::toAdj).flow().toList()
    override suspend fun between(tenantId: UUID, from: LocalDate, to: LocalDate) =
        db.sql("SELECT * FROM tax_adjustments WHERE tenant_id = :t AND doc_date BETWEEN :f AND :to ORDER BY doc_date, number, invoice_number").bind("t", tenantId).bind("f", from).bind("to", to).map(::toAdj).flow().toList()
}
