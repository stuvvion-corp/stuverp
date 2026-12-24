package org.stuvvion.stuverp.core.service.inventory

import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.inventory.*
import org.stuvvion.stuverp.core.port.output.inventory.LotRepositoryPort

/** Aplica los lotes de un movimiento dentro de su transacción. Las salidas sin indicar lote se reparten solas (FEFO). */
class LotTracker(private val repo: LotRepositoryPort) {
    suspend fun track(item: InvItem, m: InvMovement, requested: List<LotQuantity>) {
        if (item.tracking == Tracking.NONE) {
            if (requested.isNotEmpty()) throw GlValidationException("el ítem ${item.sku} no controla lotes ni series")
            return
        }
        val qty = m.quantity.abs()
        if (requested.isNotEmpty()) LotRules.validate(item.tracking, qty, requested)
        if (m.quantity.signum() > 0) receive(item, m, requested) else issue(item, m, requested)
    }

    private suspend fun receive(item: InvItem, m: InvMovement, requested: List<LotQuantity>) {
        val lots = requested.ifEmpty {
            if (item.tracking == Tracking.SERIAL) throw GlValidationException("el ítem ${item.sku} requiere los números de serie")
            listOf(LotQuantity(m.reference?.take(60) ?: "M-${m.number}", m.quantity)) // lote automático desde el documento de origen
        }
        for (l in lots.sortedBy { it.code.trim() }) { // orden fijo: sin interbloqueos
            val lot = repo.lockOrCreate(m.tenantId, item.id, l.code.trim(), l.expiry)
            if (l.expiry != null && lot.expiry != l.expiry) throw GlConflictException("el lote ${lot.code} ya existe con otro vencimiento")
            if (item.tracking == Tracking.SERIAL && repo.onHand(m.tenantId, lot.id).signum() > 0) throw GlConflictException("la serie ${lot.code} ya está en existencia")
            repo.apply(m.tenantId, m.id, lot.id, m.warehouseId, l.quantity)
        }
    }

    private suspend fun issue(item: InvItem, m: InvMovement, requested: List<LotQuantity>) {
        val balances = repo.balances(m.tenantId, item.id, m.warehouseId)
        val picks = if (requested.isEmpty()) {
            val usableFrom = if (m.type == MovementType.ISSUE) m.date else null // lo vencido no se vende ni consume
            LotRules.allocate(balances, m.quantity.abs(), usableFrom)
        } else requested.map { l ->
            val b = balances.firstOrNull { it.lot.code == l.code.trim() }
            if (b == null || b.quantity < l.quantity) throw GlConflictException("el lote o serie ${l.code.trim()} no tiene esa cantidad en la bodega")
            if (m.type == MovementType.ISSUE && b.lot.blocked) throw GlConflictException("el lote ${b.lot.code} está bloqueado por calidad")
            if (m.type == MovementType.ISSUE && b.lot.expiry?.isBefore(m.date) == true) throw GlConflictException("el lote ${b.lot.code} está vencido")
            b.lot to l.quantity
        }
        picks.forEach { (lot, take) -> repo.apply(m.tenantId, m.id, lot.id, m.warehouseId, take.negate()) }
    }

    /** Lotes que salieron en un movimiento, para que un traslado ingrese exactamente los mismos. */
    suspend fun lotsOf(item: InvItem?, m: InvMovement): List<LotQuantity> =
        if (item == null || item.tracking == Tracking.NONE) emptyList() else repo.movementLots(m.tenantId, m.id).map { it.copy(quantity = it.quantity.abs()) }
}
