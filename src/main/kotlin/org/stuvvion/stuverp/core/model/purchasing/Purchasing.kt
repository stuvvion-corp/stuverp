package org.stuvvion.stuverp.core.model.purchasing

import org.stuvvion.stuverp.core.model.gl.GlValidationException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

enum class PoStatus { DRAFT, APPROVED, PARTIAL, RECEIVED, CANCELLED }
enum class BillStatus { OPEN, PARTIAL, PAID }

data class Supplier(val id: UUID, val tenantId: UUID, val ruc: String, val name: String, val email: String?, val paymentDays: Int, val active: Boolean)
data class PoLine(val lineNo: Int, val itemId: UUID, val quantity: BigDecimal, val unitCost: BigDecimal, val receivedQty: BigDecimal) {
    val pending: BigDecimal get() = quantity - receivedQty
    val receivedValue: BigDecimal get() = (receivedQty * unitCost).setScale(2, RoundingMode.HALF_UP)
}
data class PurchaseOrder(
    val id: UUID, val tenantId: UUID, val number: Long, val supplierId: UUID, val date: LocalDate, val status: PoStatus,
    val createdBy: UUID, val approvedBy: UUID?, val billedSubtotal: BigDecimal, val lines: List<PoLine>,
) {
    val receivedValue: BigDecimal get() = lines.fold(BigDecimal.ZERO) { s, l -> s + l.receivedValue }
    val total: BigDecimal get() = lines.fold(BigDecimal.ZERO) { s, l -> s + (l.quantity * l.unitCost).setScale(2, RoundingMode.HALF_UP) }
}
data class SupplierBill(
    val id: UUID, val tenantId: UUID, val supplierId: UUID, val orderId: UUID?, val number: String, val billDate: LocalDate, val dueDate: LocalDate,
    val subtotal: BigDecimal, val tax: BigDecimal, val paid: BigDecimal, val createdBy: UUID,
) {
    val total: BigDecimal get() = subtotal + tax
    val outstanding: BigDecimal get() = total - paid
    val status: BillStatus get() = when { paid.signum() == 0 -> BillStatus.OPEN; outstanding.signum() == 0 -> BillStatus.PAID; else -> BillStatus.PARTIAL }
}
data class SupplierPayment(val id: UUID, val tenantId: UUID, val billId: UUID, val amount: BigDecimal, val date: LocalDate, val reference: String?, val createdBy: UUID)
data class AgingRow(val supplierId: UUID, val supplier: String, val current: BigDecimal, val d1to30: BigDecimal, val d31to60: BigDecimal, val d61to90: BigDecimal, val over90: BigDecimal) {
    val total: BigDecimal get() = current + d1to30 + d31to60 + d61to90 + over90
}

object PurRules {
    private val EMAIL = Regex("^[^\\s@<>\"]{1,64}@[^\\s@<>\"]{1,190}$")
    fun money(v: BigDecimal, what: String): BigDecimal {
        if (v.signum() < 0 || v.scale() > 2 || v >= BigDecimal("1000000000")) throw GlValidationException("$what inválido (≥ 0, máx. 2 decimales)")
        return v.setScale(2)
    }
    fun validateSupplier(ruc: String, name: String, email: String?, days: Int) {
        // RUC ecuatoriano: 13 dígitos, provincia 01-24 o 30, y establecimiento distinto de 000.
        if (!Regex("^[0-9]{13}$").matches(ruc) || ruc.substring(10) == "000" || (ruc.substring(0, 2).toInt() !in 1..24 && ruc.substring(0, 2) != "30"))
            throw GlValidationException("RUC inválido")
        if (name.isBlank() || name.length > 200) throw GlValidationException("nombre inválido")
        if (email != null && !EMAIL.matches(email)) throw GlValidationException("correo inválido")
        if (days !in 0..365) throw GlValidationException("días de pago fuera de rango")
    }
    /** Antigüedad por días de vencimiento: no vencido, 1-30, 31-60, 61-90, más de 90. */
    fun aging(asOf: LocalDate, bills: List<SupplierBill>, names: Map<UUID, String>): List<AgingRow> =
        bills.filter { it.outstanding.signum() > 0 }.groupBy { it.supplierId }.map { (sid, bs) ->
            fun sum(f: (Long) -> Boolean) = bs.filter { f(ChronoUnit.DAYS.between(it.dueDate, asOf)) }.fold(BigDecimal.ZERO) { s, b -> s + b.outstanding }
            AgingRow(sid, names[sid] ?: sid.toString(), sum { it <= 0 }, sum { it in 1..30 }, sum { it in 31..60 }, sum { it in 61..90 }, sum { it > 90 })
        }.sortedBy { it.supplier }
}
