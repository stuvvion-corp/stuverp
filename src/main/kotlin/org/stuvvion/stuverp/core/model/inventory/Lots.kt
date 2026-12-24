package org.stuvvion.stuverp.core.model.inventory

import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Trazabilidad del ítem: sin control, por lote (con vencimiento opcional) o por número de serie (cantidad 1). */
enum class Tracking { NONE, LOT, SERIAL }

data class Lot(val id: UUID, val itemId: UUID, val code: String, val expiry: LocalDate?, val blocked: Boolean = false)
/** Lote indicado por quien registra: código, cantidad y vencimiento (solo al ingresar). */
data class LotQuantity(val code: String, val quantity: BigDecimal, val expiry: LocalDate? = null)
data class LotBalance(val lot: Lot, val warehouseId: UUID, val quantity: BigDecimal)
data class LotTrace(val movementId: UUID, val number: Long, val type: MovementType, val date: LocalDate, val reference: String?, val warehouseId: UUID, val quantity: BigDecimal)

object LotRules {
    /** Valida los lotes indicados contra la cantidad del movimiento. */
    fun validate(tracking: Tracking, total: BigDecimal, lots: List<LotQuantity>) {
        lots.forEach {
            if (it.code.isBlank() || it.code.length > 60) throw GlValidationException("código de lote o serie inválido (1 a 60 caracteres)")
            InvRules.requireQty(it.quantity, "cantidad del lote")
            if (tracking == Tracking.SERIAL && it.quantity.compareTo(BigDecimal.ONE) != 0) throw GlValidationException("cada serie tiene cantidad 1")
        }
        if (lots.map { it.code.trim() }.toSet().size != lots.size) throw GlValidationException("lotes o series repetidos")
        if (lots.sumOf { it.quantity }.compareTo(total) != 0) throw GlValidationException("los lotes suman distinto a la cantidad del movimiento")
    }

    /**
     * Reparte una salida: primero lo que vence antes (FEFO), sin vencimiento al final. [usableFrom] excluye lo bloqueado y lo vencido antes de esa fecha;
     * null permite todo (traslados y bajas).
     */
    fun allocate(balances: List<LotBalance>, total: BigDecimal, usableFrom: LocalDate?): List<Pair<Lot, BigDecimal>> {
        var pending = total
        val out = mutableListOf<Pair<Lot, BigDecimal>>()
        for (b in balances.filter { usableFrom == null || (!it.lot.blocked && it.lot.expiry?.isBefore(usableFrom) != true) }.sortedWith(compareBy(nullsLast<LocalDate>()) { b: LotBalance -> b.lot.expiry }.thenBy { it.lot.code })) {
            if (pending.signum() == 0) break
            val take = pending.min(b.quantity)
            out += b.lot to take; pending -= take
        }
        if (pending.signum() > 0) throw GlConflictException("no hay suficiente en lotes vigentes: faltan ${pending.toPlainString()}")
        return out
    }
}
