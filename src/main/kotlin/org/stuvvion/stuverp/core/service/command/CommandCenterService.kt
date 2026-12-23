package org.stuvvion.stuverp.core.service.command

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.manufacturing.MfgStatus
import org.stuvvion.stuverp.core.model.purchasing.PoStatus
import org.stuvvion.stuverp.core.model.sales.SoStatus
import org.stuvvion.stuverp.core.port.output.intake.InboxStatus
import org.stuvvion.stuverp.core.service.approval.ApprovalService
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.intake.DocumentInboxService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.manufacturing.ManufacturingService
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import org.stuvvion.stuverp.core.service.sales.SalesOrderService
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate

data class Balance(val total: BigDecimal, val overdue: BigDecimal)
data class MonthResult(val revenue: BigDecimal, val expenses: BigDecimal, val netIncome: BigDecimal)

/** Trabajo pendiente. [capped]: el listado de origen llegó a su tope, hay al menos [count]. */
data class PendingTask(val code: String, val title: String, val count: Int, val capped: Boolean, val path: String)
data class CommandCenter(val date: LocalDate, val month: MonthResult?, val receivables: Balance?, val payables: Balance?, val inventoryValue: BigDecimal?, val tasks: List<PendingTask>)

/** Resumen del día calculado solo desde los módulos. Cada bloque aparece únicamente si la persona tiene el permiso; sin permiso es null, nunca cero. */
@Service
class CommandCenterService(
    private val access: ErpAccessService,
    private val gl: GlService,
    private val receivables: ReceivablesService,
    private val purchasing: PurchasingService,
    private val inventory: InventoryService,
    private val sales: SalesOrderService,
    private val manufacturing: ManufacturingService,
    private val approvals: ApprovalService,
    private val inbox: DocumentInboxService,
    @Qualifier("glClock") private val clock: Clock,
) {
    suspend fun today(): CommandCenter {
        val perms = access.myAccess().permissions.toSet(); val day = LocalDate.now(clock)
        fun can(p: ErpPermission) = p.name in perms
        val tasks = mutableListOf<PendingTask>()
        fun task(code: String, title: String, count: Int, cap: Int, path: String) { if (count > 0) tasks += PendingTask(code, title, count, count >= cap, path) }

        val month = if (can(ErpPermission.GL_READ)) gl.incomeStatement(day.withDayOfMonth(1), day).let { MonthResult(it.revenue, it.expenses, it.netIncome) } else null
        val ar = if (can(ErpPermission.AR_READ)) receivables.aging(day).let { l ->
            task("CUSTOMERS_OVERDUE", "Clientes con saldo vencido", l.count { it.total > it.current }, Int.MAX_VALUE, "/api/v1/receivables/aging?asOf=$day")
            Balance(l.sum { it.total }, l.sum { it.total - it.current })
        } else null
        val ap = if (can(ErpPermission.PUR_READ)) purchasing.aging(day).let { l ->
            task("SUPPLIERS_OVERDUE", "Proveedores con pagos vencidos", l.count { it.total > it.current }, Int.MAX_VALUE, "/api/v1/purchasing/aging?asOf=$day")
            task("PO_DRAFT", "Órdenes de compra por aprobar", purchasing.orders(PoStatus.DRAFT).size, 200, "/api/v1/purchasing/orders?status=DRAFT")
            Balance(l.sum { it.total }, l.sum { it.total - it.current })
        } else null
        val stock = if (can(ErpPermission.INV_READ)) {
            task("LOW_STOCK", "Existencias bajo el mínimo", inventory.lowStock().size, Int.MAX_VALUE, "/api/v1/inventory/stock/low")
            inventory.valuation().totalValue
        } else null
        if (can(ErpPermission.INV_READ) || can(ErpPermission.AR_READ)) {
            val confirmed = sales.orders(SoStatus.CONFIRMED).size; val partial = sales.orders(SoStatus.PARTIAL).size
            if (confirmed + partial > 0) tasks += PendingTask("SO_TO_DELIVER", "Pedidos por entregar", confirmed + partial, confirmed >= 200 || partial >= 200, "/api/v1/sales/orders")
        }
        if (can(ErpPermission.MFG_READ)) {
            val open = listOf(MfgStatus.RELEASED, MfgStatus.IN_PROGRESS).map { manufacturing.orders(it) }
            val late = open.flatten().count { it.dueDate.isBefore(day) }
            if (late > 0) tasks += PendingTask("MFG_LATE", "Órdenes de producción atrasadas", late, open.any { it.size >= 200 }, "/api/v1/manufacturing/orders")
        }
        if (can(ErpPermission.WF_READ)) task("APPROVALS", "Aprobaciones que esperan su decisión", approvals.myInbox().size, 500, "/api/v1/approvals/inbox")
        if (can(ErpPermission.AR_READ) || can(ErpPermission.PUR_READ))
            task("DOCUMENTS_REVIEW", "Documentos cargados que requieren revisión", inbox.recent(InboxStatus.NEEDS_REVIEW, 200).size, 200, "/api/v1/intake/inbox?status=NEEDS_REVIEW")
        return CommandCenter(day, month, ar, ap, stock, tasks)
    }

    private fun <T> Iterable<T>.sum(f: (T) -> BigDecimal) = fold(BigDecimal.ZERO) { s, x -> s + f(x) }
}
