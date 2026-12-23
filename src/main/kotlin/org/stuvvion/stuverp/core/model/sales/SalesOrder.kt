package org.stuvvion.stuverp.core.model.sales

import org.stuvvion.stuverp.core.model.gl.GlValidationException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

enum class SoStatus { QUOTE, CONFIRMED, PARTIAL, DELIVERED, CANCELLED }

data class SoLine(val lineNo: Int, val itemId: UUID, val quantity: BigDecimal, val unitPrice: BigDecimal, val discountPct: BigDecimal, val vatRate: BigDecimal, val deliveredQty: BigDecimal) {
    val pending: BigDecimal get() = quantity - deliveredQty
    /** Base de la línea: cantidad × precio − descuento, a 2 decimales. */
    val net: BigDecimal get() = (quantity * unitPrice * (HUNDRED - discountPct)).divide(HUNDRED, 2, RoundingMode.HALF_UP)
}

/** Cotización que, al confirmarse, pasa a pedido. [invoiceId] es la factura de venta registrada en cartera. */
data class SalesOrder(
    val id: UUID, val tenantId: UUID, val number: Long, val customerId: UUID, val date: LocalDate, val validUntil: LocalDate, val status: SoStatus,
    val createdBy: UUID, val invoiceId: UUID?, val lines: List<SoLine>,
) {
    val subtotal: BigDecimal get() = lines.fold(BigDecimal.ZERO.setScale(2)) { s, l -> s + l.net }
    /** IVA por tarifa sobre la suma de bases (igual que el comprobante electrónico), no línea a línea. */
    val tax: BigDecimal get() = lines.groupBy { it.vatRate.stripTrailingZeros() }.values.fold(BigDecimal.ZERO.setScale(2)) { s, l ->
        s + (l.fold(BigDecimal.ZERO) { b, x -> b + x.net } * l.first().vatRate).divide(HUNDRED, 2, RoundingMode.HALF_UP) }
    val total: BigDecimal get() = subtotal + tax
}

data class LineAvailability(val lineNo: Int, val itemId: UUID, val pending: BigDecimal, val onHand: BigDecimal, val committedToOthers: BigDecimal) {
    val shortage: BigDecimal get() = (pending - (onHand - committedToOthers).max(BigDecimal.ZERO)).max(BigDecimal.ZERO)
}

private val HUNDRED = BigDecimal(100)

object SoRules {
    private val MAX = BigDecimal("1000000000")
    fun line(n: Int, qty: BigDecimal, price: BigDecimal, discount: BigDecimal, vat: BigDecimal) {
        if (qty.signum() <= 0 || qty.scale() > 3 || qty >= MAX) throw GlValidationException("línea $n: cantidad inválida")
        if (price.signum() < 0 || price.scale() > 4 || price >= MAX) throw GlValidationException("línea $n: precio inválido")
        if (discount.signum() < 0 || discount > HUNDRED || discount.scale() > 2) throw GlValidationException("línea $n: descuento inválido (0 a 100)")
        if (vat.signum() < 0 || vat > HUNDRED || vat.scale() > 2) throw GlValidationException("línea $n: tarifa de IVA inválida")
    }
}
