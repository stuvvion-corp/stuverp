package org.stuvvion.stuverp.core.service.inventory

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.inventory.*
import org.stuvvion.stuverp.core.port.output.hr.CurrentPrincipalPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.inventory.InventoryRepositoryPort
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class StockView(val item: InvItem, val warehouse: InvWarehouse, val quantity: BigDecimal, val avgCost: BigDecimal, val value: BigDecimal, val belowMinimum: Boolean)
data class Valuation(val lines: List<StockView>, val totalValue: BigDecimal)

/**
 * Inventario multi-bodega con costo promedio ponderado. Cada movimiento bloquea la fila de stock (FOR UPDATE) dentro de la
 * transacción, así dos salidas concurrentes nunca dejan stock negativo. El kardex es inmutable; las correcciones son ajustes.
 * Solo OWNER por ahora (fail-closed); roles de bodega son un siguiente incremento.
 */
@Service
class InventoryService(
    private val principals: CurrentPrincipalPort,
    private val repo: InventoryRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private data class Actor(val userId: UUID, val tenantId: UUID)
    private suspend fun actor(): Actor {
        val p = principals.current()
        if (!p.managementRole.equals("OWNER", ignoreCase = true)) throw GlForbiddenException("Inventario requiere rol OWNER de la organización")
        return Actor(p.userId, p.tenantId)
    }
    private suspend fun log(a: Actor, action: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), a.tenantId, a.userId, action, "INVENTORY", id, null, after, Instant.now()))

    // ---------------- Catálogos ----------------
    suspend fun createWarehouse(code: String, name: String): InvWarehouse {
        val a = actor(); val c = code.trim().uppercase(); val n = name.trim()
        if (!Regex("^[A-Z0-9_-]{1,20}$").matches(c) || n.isEmpty() || n.length > 150) throw GlValidationException("código (A-Z, 0-9, _-, máx. 20) o nombre inválido")
        return uow.inTransaction {
            val w = InvWarehouse(UUID.randomUUID(), a.tenantId, c, n, true)
            if (!repo.insertWarehouse(w)) throw GlConflictException("Ya existe la bodega $c")
            log(a, "INV_WAREHOUSE_CREATED", w.id, mapOf("code" to c)); w
        }
    }
    suspend fun warehouses() = repo.warehouses(actor().tenantId)

    suspend fun createItem(sku: String, name: String, unit: String, minStock: BigDecimal): InvItem {
        val a = actor(); val s = sku.trim().uppercase(); val n = name.trim(); val u = unit.trim().uppercase()
        if (!Regex("^[A-Z0-9._-]{1,40}$").matches(s) || n.isEmpty() || n.length > 200 || !Regex("^[A-Z]{1,10}$").matches(u)) throw GlValidationException("SKU, nombre o unidad inválidos")
        if (minStock.signum() < 0 || minStock.scale() > 3) throw GlValidationException("stock mínimo inválido")
        return uow.inTransaction {
            val i = InvItem(UUID.randomUUID(), a.tenantId, s, n, u, minStock, true)
            if (!repo.insertItem(i)) throw GlConflictException("Ya existe el SKU $s")
            log(a, "INV_ITEM_CREATED", i.id, mapOf("sku" to s)); i
        }
    }
    suspend fun items(includeInactive: Boolean = false) = repo.items(actor().tenantId, includeInactive)

    // ---------------- Movimientos ----------------
    suspend fun receive(itemId: UUID, warehouseId: UUID, qty: BigDecimal, unitCost: BigDecimal, date: LocalDate, reference: String? = null, source: String = "MANUAL", sourceRef: String? = null): InvMovement {
        InvRules.requireQty(qty); InvRules.requireCost(unitCost)
        return move(MovementType.RECEIPT, itemId, warehouseId, qty, unitCost, date, reference, source, sourceRef, null)
    }

    suspend fun issue(itemId: UUID, warehouseId: UUID, qty: BigDecimal, date: LocalDate, reference: String? = null, source: String = "MANUAL", sourceRef: String? = null): InvMovement {
        InvRules.requireQty(qty)
        return move(MovementType.ISSUE, itemId, warehouseId, qty, null, date, reference, source, sourceRef, null)
    }

    /** Traslado entre bodegas: sale al costo promedio de origen y entra a ese mismo costo (el valor total se conserva). */
    suspend fun transfer(itemId: UUID, fromWh: UUID, toWh: UUID, qty: BigDecimal, date: LocalDate, reference: String? = null, sourceRef: String? = null): Pair<InvMovement, InvMovement> {
        InvRules.requireQty(qty)
        if (fromWh == toWh) throw GlValidationException("la bodega de origen y destino deben ser distintas")
        val a = actor()
        return uow.inTransaction {
            val tid = UUID.randomUUID()
            val out = move(MovementType.TRANSFER_OUT, itemId, fromWh, qty, null, date, reference, "TRANSFER", sourceRef?.let { "$it:out" }, tid, a)
            val inn = move(MovementType.TRANSFER_IN, itemId, toWh, qty, out.unitCost, date, reference, "TRANSFER", sourceRef?.let { "$it:in" }, out.transferId ?: tid, a)
            out to inn
        }
    }

    /** Ajuste por conteo físico: lleva la existencia a [countedQty]. Una diferencia positiva en stock cero requiere [unitCost]. */
    suspend fun adjustToCount(itemId: UUID, warehouseId: UUID, countedQty: BigDecimal, date: LocalDate, reason: String, unitCost: BigDecimal? = null): InvMovement? {
        if (countedQty.signum() < 0 || countedQty.scale() > 3) throw GlValidationException("cantidad contada inválida")
        val why = reason.trim(); if (why.isEmpty() || why.length > 100) throw GlValidationException("el motivo del ajuste es obligatorio (máx. 100 caracteres)")
        unitCost?.let { InvRules.requireCost(it) }
        val a = actor()
        return uow.inTransaction {
            val cur = repo.lockStock(a.tenantId, itemId, warehouseId)
            val delta = countedQty - cur.quantity
            when {
                delta.signum() == 0 -> null
                delta.signum() > 0 -> {
                    val cost = if (cur.quantity.signum() == 0) (unitCost ?: throw GlValidationException("stock en cero: indique el costo unitario del ajuste")) else cur.avgCost
                    move(MovementType.ADJUST_IN, itemId, warehouseId, delta, cost, date, why, "ADJUSTMENT", null, null, a)
                }
                else -> move(MovementType.ADJUST_OUT, itemId, warehouseId, delta.negate(), null, date, why, "ADJUSTMENT", null, null, a)
            }
        }
    }

    private suspend fun move(type: MovementType, itemId: UUID, whId: UUID, qty: BigDecimal, unitCost: BigDecimal?, date: LocalDate, reference: String?, source: String,
                             sourceRef: String?, transferId: UUID?, actor: Actor? = null): InvMovement {
        val a = actor ?: actor()
        val src = source.trim().uppercase().also { if (!Regex("^[A-Z0-9_]{1,30}$").matches(it)) throw GlValidationException("origen inválido") }
        val ref = reference?.trim()?.takeIf { it.isNotEmpty() }?.also { if (it.length > 100) throw GlValidationException("referencia demasiado larga") }
        val sref = sourceRef?.trim()?.takeIf { it.isNotEmpty() }?.also { if (it.length > 100) throw GlValidationException("referencia de origen demasiado larga") }
        if (date.year < 2000 || date.isAfter(LocalDate.now().plusDays(31))) throw GlValidationException("fecha fuera de rango")
        return if (actor != null) apply(a, type, itemId, whId, qty, unitCost, date, ref, src, sref, transferId)
        else uow.inTransaction { apply(a, type, itemId, whId, qty, unitCost, date, ref, src, sref, transferId) }
    }

    private suspend fun apply(a: Actor, type: MovementType, itemId: UUID, whId: UUID, rawQty: BigDecimal, rawCost: BigDecimal?, date: LocalDate, ref: String?, src: String,
                              sref: String?, transferId: UUID?): InvMovement {
        val qty = rawQty.setScale(3); val unitCost = rawCost?.setScale(4) // escala fija: la BD y los reportes ven siempre 3 y 4 decimales
        if (sref != null) repo.movementBySource(a.tenantId, src, sref)?.let { return it } // idempotente
        val item = repo.item(a.tenantId, itemId) ?: throw GlNotFoundException("Ítem no existe")
        repo.warehouse(a.tenantId, whId)?.also { if (!it.active) throw GlValidationException("la bodega ${it.code} está inactiva") } ?: throw GlNotFoundException("Bodega no existe")
        if (!item.active) throw GlValidationException("el ítem ${item.sku} está inactivo")
        val cur = repo.lockStock(a.tenantId, itemId, whId)
        val inbound = type == MovementType.RECEIPT || type == MovementType.TRANSFER_IN || type == MovementType.ADJUST_IN
        val (next, cost) = if (inbound) InvRules.receipt(cur, qty, unitCost!!) to unitCost else InvRules.issue(cur, qty)
        val signed = if (inbound) qty else qty.negate()
        val m = InvMovement(UUID.randomUUID(), a.tenantId, repo.nextMovementNumber(a.tenantId), itemId, whId, type, signed, cost, InvRules.value(signed, cost), date, ref, src, sref, transferId, a.userId, Instant.now())
        repo.saveStock(a.tenantId, next)
        repo.insertMovement(m)
        log(a, "INV_${type.name}", m.id, mapOf("number" to m.number, "item" to item.sku, "qty" to signed.toPlainString()))
        return m
    }

    // ---------------- Consultas ----------------
    suspend fun stock(itemId: UUID? = null, warehouseId: UUID? = null): List<StockView> {
        val a = actor()
        val items = repo.items(a.tenantId, true).associateBy { it.id }; val whs = repo.warehouses(a.tenantId).associateBy { it.id }
        return repo.stock(a.tenantId, itemId, warehouseId).mapNotNull { r ->
            val i = items[r.itemId] ?: return@mapNotNull null; val w = whs[r.warehouseId] ?: return@mapNotNull null
            StockView(i, w, r.quantity, r.avgCost, r.value, r.quantity < i.minStock)
        }.sortedWith(compareBy({ it.item.sku }, { it.warehouse.code }))
    }
    suspend fun lowStock() = stock().filter { it.belowMinimum }
    suspend fun valuation(): Valuation = stock().let { l -> Valuation(l, l.fold(BigDecimal.ZERO) { s, v -> s + v.value }) }

    suspend fun kardex(itemId: UUID, warehouseId: UUID?, from: LocalDate, to: LocalDate): List<InvMovement> {
        val a = actor()
        if (to.isBefore(from) || java.time.temporal.ChronoUnit.DAYS.between(from, to) > 3700) throw GlValidationException("rango de fechas inválido")
        repo.item(a.tenantId, itemId) ?: throw GlNotFoundException("Ítem no existe")
        return repo.kardex(a.tenantId, itemId, warehouseId, from, to, 1000)
    }
}
