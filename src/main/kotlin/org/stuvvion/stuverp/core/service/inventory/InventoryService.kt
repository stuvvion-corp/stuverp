package org.stuvvion.stuverp.core.service.inventory

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.inventory.*
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.inventory.InventoryRepositoryPort
import org.stuvvion.stuverp.core.service.gl.GlService
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

private const val INVENTORY = "1.1.4.01"

data class StockView(val item: InvItem, val warehouse: InvWarehouse, val quantity: BigDecimal, val avgCost: BigDecimal, val value: BigDecimal, val belowMinimum: Boolean)
data class Valuation(val lines: List<StockView>, val totalValue: BigDecimal)

/**
 * Inventario multi-bodega con costo promedio ponderado. Cada movimiento bloquea la fila de stock (FOR UPDATE) dentro de la
 * transacción, así dos salidas concurrentes nunca dejan stock negativo. El kardex es inmutable; las correcciones son ajustes.
 * RBAC por permiso INV_READ / INV_WRITE (fail-closed).
 */
@Service
class InventoryService(
    private val access: ErpAccessService,
    private val repo: InventoryRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
    private val gl: GlService,
) {
    private data class Actor(val userId: UUID, val tenantId: UUID)
    private suspend fun actor(p: ErpPermission = ErpPermission.INV_WRITE): Actor = access.require(p).let { Actor(it.userId, it.tenantId) }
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
    suspend fun warehouses() = repo.warehouses(actor(ErpPermission.INV_READ).tenantId)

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
    suspend fun items(includeInactive: Boolean = false) = repo.items(actor(ErpPermission.INV_READ).tenantId, includeInactive)

    // ---------------- Movimientos ----------------
    suspend fun receive(itemId: UUID, warehouseId: UUID, qty: BigDecimal, unitCost: BigDecimal, date: LocalDate, reference: String? = null, source: String = "MANUAL", sourceRef: String? = null, offsetAccountCode: String? = null): InvMovement {
        InvRules.requireQty(qty); InvRules.requireCost(unitCost)
        offsetAccountCode?.let { if (!Regex("^[0-9.]{1,20}$").matches(it)) throw GlValidationException("cuenta contrapartida inválida") }
        return move(MovementType.RECEIPT, itemId, warehouseId, qty, unitCost, date, reference, source, sourceRef, null, offset = offsetAccountCode)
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
                             sourceRef: String?, transferId: UUID?, actor: Actor? = null, offset: String? = null): InvMovement {
        val a = actor ?: actor()
        val src = source.trim().uppercase().also { if (!Regex("^[A-Z0-9_]{1,30}$").matches(it)) throw GlValidationException("origen inválido") }
        val ref = reference?.trim()?.takeIf { it.isNotEmpty() }?.also { if (it.length > 100) throw GlValidationException("referencia demasiado larga") }
        val sref = sourceRef?.trim()?.takeIf { it.isNotEmpty() }?.also { if (it.length > 100) throw GlValidationException("referencia de origen demasiado larga") }
        if (date.year < 2000 || date.isAfter(LocalDate.now().plusDays(31))) throw GlValidationException("fecha fuera de rango")
        return if (actor != null) apply(a, type, itemId, whId, qty, unitCost, date, ref, src, sref, transferId, offset)
        else uow.inTransaction { apply(a, type, itemId, whId, qty, unitCost, date, ref, src, sref, transferId, offset) }
    }

    private suspend fun apply(a: Actor, type: MovementType, itemId: UUID, whId: UUID, rawQty: BigDecimal, rawCost: BigDecimal?, date: LocalDate, ref: String?, src: String,
                              sref: String?, transferId: UUID?, offset: String? = null): InvMovement {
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
        postToLedger(m, item, offset)
        log(a, "INV_${type.name}", m.id, mapOf("number" to m.number, "item" to item.sku, "qty" to signed.toPlainString()))
        return m
    }

    /**
     * Asiento automático por movimiento (mismo commit que el kardex; idempotente por movimiento). Traslados no generan asiento (el valor se conserva).
     * Recepción: Dr 1.1.4.01 Inventario / Cr contrapartida (default 2.1.1.01 Proveedores). Salida: Dr 5.1 Costo de ventas / Cr 1.1.4.01.
     * Ajuste: contra 5.2.6 (faltante = gasto, sobrante = crédito). Si el plan de cuentas no existe, no se contabiliza.
     */
    private suspend fun postToLedger(m: InvMovement, item: InvItem, offset: String?) {
        val v = m.totalCost.abs(); if (v.signum() == 0) return
        val z = BigDecimal.ZERO
        val (dr, cr) = when (m.type) {
            MovementType.RECEIPT -> INVENTORY to (offset ?: "2.1.1.01")
            MovementType.ISSUE -> "5.1" to INVENTORY
            MovementType.ADJUST_IN -> INVENTORY to "5.2.6"
            MovementType.ADJUST_OUT -> "5.2.6" to INVENTORY
            else -> return
        }
        gl.postAutomatic(m.date, "Inventario ${m.type} #${m.number} ${item.sku}", "INV", m.id.toString(), listOf(dr to (v to z), cr to (z to v)))
    }

    // ---------------- Consultas ----------------
    suspend fun stock(itemId: UUID? = null, warehouseId: UUID? = null): List<StockView> {
        val a = actor(ErpPermission.INV_READ)
        val items = repo.items(a.tenantId, true).associateBy { it.id }; val whs = repo.warehouses(a.tenantId).associateBy { it.id }
        return repo.stock(a.tenantId, itemId, warehouseId).mapNotNull { r ->
            val i = items[r.itemId] ?: return@mapNotNull null; val w = whs[r.warehouseId] ?: return@mapNotNull null
            StockView(i, w, r.quantity, r.avgCost, r.value, r.quantity < i.minStock)
        }.sortedWith(compareBy({ it.item.sku }, { it.warehouse.code }))
    }
    suspend fun lowStock() = stock().filter { it.belowMinimum }
    suspend fun valuation(): Valuation = stock().let { l -> Valuation(l, l.fold(BigDecimal.ZERO) { s, v -> s + v.value }) }

    suspend fun kardex(itemId: UUID, warehouseId: UUID?, from: LocalDate, to: LocalDate): List<InvMovement> {
        val a = actor(ErpPermission.INV_READ)
        if (to.isBefore(from) || java.time.temporal.ChronoUnit.DAYS.between(from, to) > 3700) throw GlValidationException("rango de fechas inválido")
        repo.item(a.tenantId, itemId) ?: throw GlNotFoundException("Ítem no existe")
        return repo.kardex(a.tenantId, itemId, warehouseId, from, to, 1000)
    }
}
