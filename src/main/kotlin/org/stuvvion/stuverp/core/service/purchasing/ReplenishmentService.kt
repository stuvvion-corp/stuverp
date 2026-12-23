package org.stuvvion.stuverp.core.service.purchasing

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.purchasing.PurchaseOrder
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.inventory.InventoryRepositoryPort
import org.stuvvion.stuverp.core.port.output.purchasing.PurchasingRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

/** [supplierId] y [unitCost] salen de la última compra del ítem; nulos si nunca se compró (hay que elegir proveedor a mano). */
data class ReorderSuggestion(val itemId: UUID, val sku: String, val name: String, val onHand: BigDecimal, val onOrder: BigDecimal, val minStock: BigDecimal,
    val quantity: BigDecimal, val supplierId: UUID?, val unitCost: BigDecimal?)
data class ReplenishmentResult(val orders: List<PurchaseOrder>, val withoutSupplier: List<ReorderSuggestion>)

/**
 * Reposición: ítems cuya existencia total más lo ya pedido está por debajo del mínimo. Pide hasta `mínimo × cobertura`.
 * Genera órdenes de compra en BORRADOR, una por proveedor: nada se compra sin que otra persona apruebe la orden.
 * Repetirla no duplica pedidos, porque los borradores ya cuentan como pedido.
 */
@Service
class ReplenishmentService(
    private val access: ErpAccessService,
    private val purchasing: PurchasingService,
    private val repo: PurchasingRepositoryPort,
    private val stock: InventoryRepositoryPort,
    private val uow: HrUnitOfWork,
) {
    suspend fun suggest(coverage: BigDecimal): List<ReorderSuggestion> = compute(access.require(ErpPermission.PUR_READ).tenantId, coverage)

    suspend fun generate(coverage: BigDecimal, date: LocalDate): ReplenishmentResult {
        val t = access.require(ErpPermission.PUR_WRITE).tenantId
        return uow.inTransaction {
            repo.lockOrderCreation(t)                                                   // dos ejecuciones simultáneas no piden lo mismo
            val (ready, manual) = compute(t, coverage).partition { it.supplierId != null }
            val orders = ready.groupBy { it.supplierId!! }.flatMap { (s, l) -> l.chunked(200).map { c -> purchasing.createOrder(s, date, c.map { NewPoLine(it.itemId, it.quantity, it.unitCost!!) }) } }
            ReplenishmentResult(orders, manual)
        }
    }

    private suspend fun compute(t: UUID, coverage: BigDecimal): List<ReorderSuggestion> {
        if (coverage < BigDecimal.ONE || coverage > BigDecimal.TEN) throw GlValidationException("la cobertura debe estar entre 1 y 10 veces el mínimo")
        val onHand = stock.stock(t, null, null).groupBy { it.itemId }.mapValues { (_, l) -> l.fold(BigDecimal.ZERO) { s, r -> s + r.quantity } }
        val onOrder = repo.pendingByItem(t); val last = repo.lastPurchaseByItem(t)
        return stock.items(t, false).filter { it.minStock.signum() > 0 }.mapNotNull { i ->
            val have = onHand[i.id] ?: BigDecimal.ZERO; val coming = onOrder[i.id] ?: BigDecimal.ZERO
            if (have + coming >= i.minStock) return@mapNotNull null
            val qty = (i.minStock * coverage - have - coming).setScale(3, RoundingMode.CEILING)
            ReorderSuggestion(i.id, i.sku, i.name, have, coming, i.minStock, qty, last[i.id]?.first, last[i.id]?.second)
        }.sortedBy { it.sku }
    }
}
