package org.stuvvion.stuverp.core.service.manufacturing

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.inventory.InvRules
import org.stuvvion.stuverp.core.model.manufacturing.*
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.inventory.InventoryRepositoryPort
import org.stuvvion.stuverp.core.port.output.manufacturing.ManufacturingRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Producción: receta → orden → liberación → reportes parciales. Cada reporte consume insumos y da entrada al terminado a costo real en una sola
 * transacción (kardex y mayor cuadrados). MFG_WRITE planifica; reportar exige además INV_WRITE porque mueve existencias.
 */
@Service
class ManufacturingService(
    private val access: ErpAccessService,
    private val repo: ManufacturingRepositoryPort,
    private val stock: InventoryRepositoryPort,
    private val inventory: InventoryService,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
    @Qualifier("glClock") private val clock: Clock,
) {
    private data class Actor(val userId: UUID, val tenantId: UUID)
    private suspend fun actor(p: ErpPermission = ErpPermission.MFG_WRITE) = access.require(p).let { Actor(it.userId, it.tenantId) }
    private suspend fun reader() = actor(ErpPermission.MFG_READ).tenantId
    private suspend fun log(a: Actor, action: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), a.tenantId, a.userId, action, "MANUFACTURING", id, null, after, Instant.now(clock)))
    private suspend fun locked(a: Actor, id: UUID) = repo.order(a.tenantId, id, true) ?: throw GlNotFoundException("Orden de producción no existe")

    suspend fun createBom(name: String, itemId: UUID, outputQty: BigDecimal, lines: List<MfgBomLine>): MfgBom {
        val a = actor(); val n = name.trim()
        if (n.isEmpty() || n.length > 150) throw GlValidationException("nombre de receta inválido (máx. 150)")
        MfgRules.bom(itemId, outputQty, lines)
        val known = stock.items(a.tenantId, false).map { it.id }.toSet()
        (lines.map { it.itemId } + itemId).firstOrNull { it !in known }?.let { throw GlValidationException("ítem inexistente o inactivo: $it") }
        return uow.inTransaction {
            val b = MfgBom(UUID.randomUUID(), a.tenantId, n, itemId, outputQty.setScale(3), true, lines.map { it.copy(quantity = it.quantity.setScale(3), scrapPct = it.scrapPct.setScale(2)) })
            if (!repo.insertBom(b)) throw GlConflictException("Ya existe la receta $n")
            log(a, "MFG_BOM_CREATED", b.id, mapOf("name" to n)); b
        }
    }
    suspend fun boms() = repo.boms(reader())
    suspend fun setBomActive(id: UUID, active: Boolean) {
        val a = actor()
        uow.inTransaction {
            if (!repo.setBomActive(a.tenantId, id, active)) throw GlNotFoundException("Receta no existe")
            log(a, if (active) "MFG_BOM_ENABLED" else "MFG_BOM_DISABLED", id, emptyMap())
        }
    }

    suspend fun plan(bomId: UUID, quantity: BigDecimal, dueDate: LocalDate): MfgOrder {
        val a = actor(); InvRules.requireQty(quantity)
        if (dueDate.isBefore(LocalDate.now(clock)) || dueDate.isAfter(LocalDate.now(clock).plusYears(2))) throw GlValidationException("fecha de entrega fuera de rango")
        val b = repo.bom(a.tenantId, bomId) ?: throw GlNotFoundException("Receta no existe")
        if (!b.active) throw GlValidationException("la receta ${b.name} está inactiva")
        return uow.inTransaction {
            val o = MfgOrder(UUID.randomUUID(), a.tenantId, repo.nextNumber(a.tenantId), b.id, b.itemId, quantity.setScale(3), InvRules.ZERO3, dueDate, MfgStatus.PLANNED, a.userId,
                b.lines.map { MfgOrderLine(it.itemId, MfgRules.required(b, it, quantity), InvRules.ZERO3) })
            repo.insertOrder(o); log(a, "MFG_PLANNED", o.id, mapOf("number" to o.number, "quantity" to o.quantity.toPlainString())); o
        }
    }
    suspend fun release(id: UUID) = transition(id, setOf(MfgStatus.PLANNED), MfgStatus.RELEASED, "MFG_RELEASED")
    suspend fun cancel(id: UUID) = transition(id, setOf(MfgStatus.PLANNED, MfgStatus.RELEASED), MfgStatus.CANCELLED, "MFG_CANCELLED")
    /** Cierra una orden con producción menor a la planificada. */
    suspend fun close(id: UUID) = transition(id, setOf(MfgStatus.IN_PROGRESS), MfgStatus.DONE, "MFG_CLOSED_SHORT")

    private suspend fun transition(id: UUID, from: Set<MfgStatus>, to: MfgStatus, action: String): MfgOrder {
        val a = actor()
        return uow.inTransaction {
            val o = locked(a, id)
            if (o.status !in from) throw GlConflictException("la orden ${o.number} está ${o.status}: no puede pasar a $to")
            repo.setStatus(a.tenantId, id, to); log(a, action, id, mapOf("number" to o.number, "produced" to o.produced.toPlainString())); o.copy(status = to)
        }
    }

    /** Reporta producción buena. [ref] identifica el reporte: reenviarlo devuelve el original sin volver a consumir. */
    suspend fun report(id: UUID, ref: String, warehouseId: UUID, quantity: BigDecimal, date: LocalDate, conversionCost: BigDecimal = BigDecimal.ZERO, absorptionAccount: String? = null): MfgReport {
        val a = actor(); access.require(ErpPermission.INV_WRITE); InvRules.requireQty(quantity)
        val r = ref.trim(); if (!Regex("^[A-Za-z0-9._-]{1,20}$").matches(r)) throw GlValidationException("referencia inválida (A-Z, 0-9, . _ -, máx. 20)")
        return uow.inTransaction {
            val o = locked(a, id)
            repo.report(a.tenantId, id, r)?.let { return@inTransaction it }
            if (o.status != MfgStatus.RELEASED && o.status != MfgStatus.IN_PROGRESS) throw GlConflictException("la orden ${o.number} está ${o.status}: no admite reportes")
            val after = o.produced + quantity
            if (after > o.quantity) throw GlConflictException("se reporta ${quantity.toPlainString()} y solo faltan ${(o.quantity - o.produced).toPlainString()}")
            val use = o.lines.associate { it.itemId to MfgRules.consumption(it.required, o.quantity, o.produced, after) }.filterValues { it.signum() > 0 }
            val t = inventory.transform(warehouseId, use, o.itemId, quantity, conversionCost, absorptionAccount?.trim()?.ifEmpty { null }, date, "OP-${o.number}", "$id:$r")
            val rep = MfgReport(UUID.randomUUID(), a.tenantId, id, r, quantity.setScale(3), t.materialCost, conversionCost.setScale(2), t.unitCost, date, a.userId)
            repo.insertReport(rep); repo.addProduced(a.tenantId, id, quantity, use)
            repo.setStatus(a.tenantId, id, if (after.compareTo(o.quantity) == 0) MfgStatus.DONE else MfgStatus.IN_PROGRESS)
            log(a, "MFG_REPORTED", id, mapOf("number" to o.number, "ref" to r, "quantity" to quantity.toPlainString(), "unitCost" to t.unitCost.toPlainString())); rep
        }
    }

    suspend fun orders(status: MfgStatus?) = repo.orders(reader(), status)
    suspend fun order(id: UUID) = repo.order(reader(), id, false) ?: throw GlNotFoundException("Orden de producción no existe")
    suspend fun reports(id: UUID) = order(id).let { repo.reports(it.tenantId, id) }

    /** Faltante de insumos de la orden frente a las existencias totales. */
    suspend fun materials(id: UUID): List<MaterialNeed> {
        val o = order(id); val onHand = stock.stock(o.tenantId, null, null).groupBy { it.itemId }.mapValues { (_, l) -> l.fold(BigDecimal.ZERO) { s, r -> s + r.quantity } }
        return o.lines.map { MaterialNeed(it.itemId, it.pending, onHand[it.itemId] ?: BigDecimal.ZERO) }
    }
}
