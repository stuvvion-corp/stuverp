package org.stuvvion.stuverp.core.model.manufacturing

import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.inventory.InvRules
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

/** Receta: [outputQty] unidades del terminado requieren las cantidades de [lines]; la merma ([MfgBomLine.scrapPct]) se suma al consumo. */
data class MfgBomLine(val itemId: UUID, val quantity: BigDecimal, val scrapPct: BigDecimal)
data class MfgBom(val id: UUID, val tenantId: UUID, val name: String, val itemId: UUID, val outputQty: BigDecimal, val active: Boolean, val lines: List<MfgBomLine>)

enum class MfgStatus { PLANNED, RELEASED, IN_PROGRESS, DONE, CANCELLED }

/** Insumo de la orden: copia de la receta al planificar, para que editar la receta no altere órdenes en curso. */
data class MfgOrderLine(val itemId: UUID, val required: BigDecimal, val consumed: BigDecimal) {
    val pending: BigDecimal get() = (required - consumed).max(BigDecimal.ZERO)
}
data class MfgOrder(val id: UUID, val tenantId: UUID, val number: Long, val bomId: UUID, val itemId: UUID, val quantity: BigDecimal, val produced: BigDecimal,
                    val dueDate: LocalDate, val status: MfgStatus, val createdBy: UUID, val lines: List<MfgOrderLine>)

data class MfgReport(val id: UUID, val tenantId: UUID, val orderId: UUID, val ref: String, val quantity: BigDecimal, val materialCost: BigDecimal,
                     val conversionCost: BigDecimal, val unitCost: BigDecimal, val date: LocalDate, val createdBy: UUID)
data class MaterialNeed(val itemId: UUID, val pending: BigDecimal, val onHand: BigDecimal) {
    val shortage: BigDecimal get() = (pending - onHand).max(BigDecimal.ZERO)
}

object MfgRules {
    private val HUNDRED = BigDecimal(100)
    fun bom(outputItem: UUID, outputQty: BigDecimal, lines: List<MfgBomLine>) {
        InvRules.requireQty(outputQty, "cantidad de la receta")
        if (lines.isEmpty() || lines.size > 200) throw GlValidationException("la receta requiere entre 1 y 200 insumos")
        if (lines.map { it.itemId }.toSet().size != lines.size) throw GlValidationException("la receta repite un insumo")
        lines.forEach {
            InvRules.requireQty(it.quantity, "insumo")
            if (it.itemId == outputItem) throw GlValidationException("el producto terminado no puede ser su propio insumo")
            if (it.scrapPct.signum() < 0 || it.scrapPct > HUNDRED || it.scrapPct.scale() > 2) throw GlValidationException("merma inválida: entre 0 y 100 %")
        }
    }
    /** Necesidad total de un insumo; se redondea hacia arriba para no planificar de menos. */
    fun required(bom: MfgBom, l: MfgBomLine, qty: BigDecimal): BigDecimal =
        (l.quantity * qty * (HUNDRED + l.scrapPct)).divide(bom.outputQty * HUNDRED, 3, RoundingMode.CEILING)

    /** Consumo de este reporte: diferencia entre acumulados, así la suma de reportes parciales es exactamente lo requerido. */
    fun consumption(required: BigDecimal, planned: BigDecimal, before: BigDecimal, after: BigDecimal): BigDecimal {
        fun upTo(q: BigDecimal) = (required * q).divide(planned, 3, RoundingMode.HALF_UP)
        return upTo(after) - upTo(before)
    }
}
