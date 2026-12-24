package org.stuvvion.stuverp.core.model.purchasing

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

enum class RequisitionStatus { PENDING, APPROVED, REJECTED, AWARDED }
data class RequisitionLine(val lineNo: Int, val itemId: UUID, val quantity: BigDecimal)
data class Requisition(
    val id: UUID, val tenantId: UUID, val number: Long, val reason: String, val neededBy: LocalDate?, val status: RequisitionStatus,
    val createdBy: UUID, val decidedBy: UUID?, val orderId: UUID?, val awardReason: String?, val lines: List<RequisitionLine>,
)
data class QuoteLine(val lineNo: Int, val unitCost: BigDecimal)
data class SupplierQuote(val id: UUID, val requisitionId: UUID, val supplierId: UUID, val reference: String, val deliveryDays: Int, val validUntil: LocalDate, val lines: List<QuoteLine>)
/** Cotización con su total frente a la requisición. [cheapest]: menor total entre las vigentes. */
data class ComparedQuote(val quote: SupplierQuote, val total: BigDecimal, val expired: Boolean, val cheapest: Boolean)

object RequisitionRules {
    fun total(r: Requisition, q: SupplierQuote): BigDecimal {
        val costs = q.lines.associate { it.lineNo to it.unitCost }
        return r.lines.fold(BigDecimal.ZERO) { s, l -> s + l.quantity * costs.getValue(l.lineNo) }.setScale(2, RoundingMode.HALF_UP)
    }

    fun compare(r: Requisition, quotes: List<SupplierQuote>, today: LocalDate): List<ComparedQuote> {
        val rows = quotes.map { ComparedQuote(it, total(r, it), it.validUntil.isBefore(today), false) }
        val best = rows.filterNot { it.expired }.minOfOrNull { it.total }
        return rows.map { it.copy(cheapest = !it.expired && best != null && it.total.compareTo(best) == 0) }.sortedWith(compareBy({ it.expired }, { it.total }, { it.quote.deliveryDays }))
    }
}
