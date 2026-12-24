package org.stuvvion.stuverp.core.model.inventory

import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class InvWarehouse(val id: UUID, val tenantId: UUID, val code: String, val name: String, val active: Boolean)
data class InvItem(val id: UUID, val tenantId: UUID, val sku: String, val name: String, val unit: String, val minStock: BigDecimal, val active: Boolean, val tracking: Tracking = Tracking.NONE)

enum class MovementType { RECEIPT, ISSUE, TRANSFER_OUT, TRANSFER_IN, ADJUST_IN, ADJUST_OUT }

/** Cantidad y costo total con signo: entradas (+), salidas (−). */
data class InvMovement(
    val id: UUID, val tenantId: UUID, val number: Long, val itemId: UUID, val warehouseId: UUID, val type: MovementType,
    val quantity: BigDecimal, val unitCost: BigDecimal, val totalCost: BigDecimal, val date: LocalDate, val reference: String?,
    val source: String, val sourceRef: String?, val transferId: UUID?, val createdBy: UUID, val createdAt: Instant,
)

data class StockRow(val itemId: UUID, val warehouseId: UUID, val quantity: BigDecimal, val avgCost: BigDecimal) {
    val value: BigDecimal get() = InvRules.value(quantity, avgCost)
}

object InvRules {
    private val MAX_QTY = BigDecimal("1000000000")
    val ZERO3: BigDecimal = BigDecimal.ZERO.setScale(3)

    fun requireQty(q: BigDecimal, what: String = "cantidad") {
        if (q.signum() <= 0) throw GlValidationException("$what debe ser mayor a cero")
        if (q.scale() > 3) throw GlValidationException("$what: máximo 3 decimales")
        if (q >= MAX_QTY) throw GlValidationException("$what fuera de rango")
    }
    fun requireCost(c: BigDecimal) {
        if (c.signum() < 0) throw GlValidationException("el costo no puede ser negativo")
        if (c.scale() > 4) throw GlValidationException("costo: máximo 4 decimales")
        if (c >= MAX_QTY) throw GlValidationException("costo fuera de rango")
    }

    fun value(qty: BigDecimal, avg: BigDecimal): BigDecimal = (qty * avg).setScale(2, RoundingMode.HALF_UP)

    /** Costo promedio ponderado tras una entrada. */
    fun receipt(s: StockRow, qty: BigDecimal, unitCost: BigDecimal): StockRow {
        val q = s.quantity + qty
        val avg = if (q.signum() == 0) BigDecimal.ZERO.setScale(4) else ((s.quantity * s.avgCost + qty * unitCost).divide(q, 4, RoundingMode.HALF_UP))
        return s.copy(quantity = q, avgCost = avg)
    }

    /** Salida al costo promedio vigente; nunca deja stock negativo. */
    fun issue(s: StockRow, qty: BigDecimal): Pair<StockRow, BigDecimal> {
        if (qty > s.quantity) throw GlConflictException("stock insuficiente: disponible ${s.quantity.toPlainString()}, solicitado ${qty.toPlainString()}")
        val left = s.quantity - qty
        return s.copy(quantity = left, avgCost = if (left.signum() == 0) BigDecimal.ZERO.setScale(4) else s.avgCost) to s.avgCost
    }
}
