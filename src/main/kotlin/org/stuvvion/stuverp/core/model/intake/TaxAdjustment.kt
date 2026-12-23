package org.stuvvion.stuverp.core.model.intake

import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

enum class AdjustmentKind { CREDIT_NOTE, WITHHOLDING }

/** Comprobante que rebaja el saldo de una factura: exactamente una de [arInvoiceId] (venta) o [apBillId] (compra). */
data class TaxAdjustment(val id: UUID, val tenantId: UUID, val kind: AdjustmentKind, val arInvoiceId: UUID?, val apBillId: UUID?, val invoiceNumber: String,
    val number: String, val accessKey: String, val date: LocalDate, val amount: BigDecimal, val vat: BigDecimal, val createdBy: UUID) {
    val total: BigDecimal get() = amount + vat
}
