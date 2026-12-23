package org.stuvvion.stuverp.core.service.sales

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.sales.*
import org.stuvvion.stuverp.core.port.output.approval.ApprovalGate
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.inventory.InventoryRepositoryPort
import org.stuvvion.stuverp.core.port.output.receivables.ReceivablesRepositoryPort
import org.stuvvion.stuverp.core.port.output.sales.SalesOrderRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class NewSoLine(val itemId: UUID, val quantity: BigDecimal, val unitPrice: BigDecimal, val discountPct: BigDecimal = BigDecimal.ZERO, val vatRate: BigDecimal)
data class DeliveryLine(val lineNo: Int, val quantity: BigDecimal)

/**
 * Ciclo de venta: cotización → pedido → entrega → factura en cartera. Vende AR_WRITE; entrega INV_WRITE (quien vende no saca mercadería).
 * Confirmar respeta el cupo de crédito y la regla de aprobación `SALES_ORDER` si está configurada. La entrega descuenta kardex y asienta el costo.
 * La factura electrónica la emite el producto de facturación: aquí se registra su número en cartera una sola vez por pedido.
 */
@Service
class SalesOrderService(
    private val access: ErpAccessService,
    private val repo: SalesOrderRepositoryPort,
    private val customers: ReceivablesRepositoryPort,
    private val receivables: ReceivablesService,
    private val stock: InventoryRepositoryPort,
    private val inventory: InventoryService,
    private val approvals: ApprovalGate,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
    @Qualifier("glClock") private val clock: Clock,
) {
    private data class Actor(val userId: UUID, val tenantId: UUID)
    private suspend fun actor(p: ErpPermission) = access.require(p).let { Actor(it.userId, it.tenantId) }
    private suspend fun reader(): UUID {
        val me = access.myAccess()
        if (ErpPermission.AR_READ.name !in me.permissions && ErpPermission.INV_READ.name !in me.permissions) throw GlForbiddenException("Permiso requerido: AR_READ o INV_READ")
        return me.tenantId
    }
    private suspend fun log(a: Actor, action: String, o: SalesOrder, extra: Map<String, Any?> = emptyMap()) =
        audit.record(HrAuditEvent(UUID.randomUUID(), a.tenantId, a.userId, action, "SALES_ORDER", o.id, null, mapOf("number" to o.number) + extra, Instant.now(clock)))
    private suspend fun locked(a: Actor, id: UUID) = repo.order(a.tenantId, id, true) ?: throw GlNotFoundException("Pedido no existe")

    suspend fun quote(customerId: UUID, date: LocalDate, validUntil: LocalDate, lines: List<NewSoLine>): SalesOrder {
        val a = actor(ErpPermission.AR_WRITE)
        if (lines.isEmpty() || lines.size > 200) throw GlValidationException("la cotización requiere entre 1 y 200 líneas")
        if (date.year < 2000 || date.isAfter(LocalDate.now(clock).plusDays(31)) || validUntil.isBefore(date) || validUntil.isAfter(date.plusYears(1))) throw GlValidationException("fechas inválidas")
        val c = customers.customer(a.tenantId, customerId, false) ?: throw GlNotFoundException("Cliente no existe")
        if (!c.active) throw GlValidationException("el cliente está inactivo")
        val known = stock.items(a.tenantId, false).map { it.id }.toSet()
        val clean = lines.mapIndexed { i, l ->
            if (l.itemId !in known) throw GlValidationException("línea ${i + 1}: ítem inexistente o inactivo")
            SoRules.line(i + 1, l.quantity, l.unitPrice, l.discountPct, l.vatRate)
            SoLine(i + 1, l.itemId, l.quantity.setScale(3), l.unitPrice.setScale(4), l.discountPct.setScale(2), l.vatRate.setScale(2), BigDecimal.ZERO.setScale(3))
        }
        return uow.inTransaction {
            val o = SalesOrder(UUID.randomUUID(), a.tenantId, repo.nextNumber(a.tenantId), customerId, date, validUntil, SoStatus.QUOTE, a.userId, null, clean)
            if (o.subtotal.signum() == 0) throw GlValidationException("el total debe ser mayor a cero")
            repo.insert(o); log(a, "SO_QUOTED", o, mapOf("total" to o.total.toPlainString())); o
        }
    }

    suspend fun confirm(id: UUID): SalesOrder {
        val a = actor(ErpPermission.AR_WRITE)
        return uow.inTransaction {
            val o = locked(a, id)
            if (o.status != SoStatus.QUOTE) throw GlConflictException("solo se confirma una cotización (actual: ${o.status})")
            if (o.validUntil.isBefore(LocalDate.now(clock))) throw GlConflictException("la cotización venció el ${o.validUntil}")
            val c = customers.customer(a.tenantId, o.customerId, true) ?: throw GlNotFoundException("Cliente no existe")
            if (!c.active) throw GlValidationException("el cliente está inactivo")
            if (c.creditLimit.signum() > 0 && customers.outstandingOf(a.tenantId, c.id) + o.total > c.creditLimit)
                throw GlConflictException("el pedido excede el cupo de crédito del cliente (${c.creditLimit.toPlainString()})")
            approvals.requireApproved(a.tenantId, "SALES_ORDER", id, o.total)
            repo.setStatus(a.tenantId, id, SoStatus.CONFIRMED); log(a, "SO_CONFIRMED", o); o.copy(status = SoStatus.CONFIRMED)
        }
    }

    /** Entrega total o parcial. [ref] identifica la entrega: reenviarla no descuenta dos veces. */
    suspend fun deliver(id: UUID, ref: String, warehouseId: UUID, date: LocalDate, lines: List<DeliveryLine>): SalesOrder {
        val a = actor(ErpPermission.INV_WRITE); val r = ref.trim()
        if (r.isEmpty() || r.length > 50) throw GlValidationException("referencia de entrega obligatoria (máx. 50)")
        if (lines.isEmpty() || lines.map { it.lineNo }.toSet().size != lines.size) throw GlValidationException("líneas de entrega vacías o repetidas")
        return uow.inTransaction {
            val o = locked(a, id)
            if (!repo.registerDelivery(a.tenantId, id, r)) return@inTransaction o
            if (o.status != SoStatus.CONFIRMED && o.status != SoStatus.PARTIAL) throw GlConflictException("el pedido ${o.number} está ${o.status}: no admite entregas")
            val byNo = o.lines.associateBy { it.lineNo }
            // Orden fijo por ítem: dos entregas simultáneas bloquean el stock en la misma secuencia.
            lines.map { it to (byNo[it.lineNo] ?: throw GlValidationException("línea ${it.lineNo} no existe en el pedido")) }.sortedBy { it.second.itemId }.forEach { (d, l) ->
                if (d.quantity.signum() <= 0 || d.quantity.scale() > 3) throw GlValidationException("línea ${d.lineNo}: cantidad inválida")
                if (d.quantity > l.pending) throw GlConflictException("línea ${d.lineNo}: se entrega ${d.quantity.toPlainString()} y solo hay ${l.pending.toPlainString()} pendiente")
                inventory.issue(l.itemId, warehouseId, d.quantity, date, "PV-${o.number}", "SALES", "so:$id:$r:${d.lineNo}")
                repo.addDelivered(id, d.lineNo, d.quantity)
            }
            val after = repo.order(a.tenantId, id, false)!!
            val next = if (after.lines.all { it.pending.signum() == 0 }) SoStatus.DELIVERED else SoStatus.PARTIAL
            repo.setStatus(a.tenantId, id, next); log(a, "SO_DELIVERED", o, mapOf("ref" to r, "status" to next.name)); after.copy(status = next)
        }
    }

    /** Registra en cartera la factura del pedido completo. Reintentar devuelve el mismo pedido facturado. */
    suspend fun invoice(id: UUID, number: String, date: LocalDate, revenueAccountCode: String = "4.1"): SalesOrder {
        val a = actor(ErpPermission.AR_WRITE)
        return uow.inTransaction {
            val o = locked(a, id)
            if (o.invoiceId != null) return@inTransaction o
            if (o.status == SoStatus.QUOTE || o.status == SoStatus.CANCELLED) throw GlConflictException("el pedido está ${o.status}: no se puede facturar")
            // Si la factura ya entró por su XML autorizado se enlaza; nunca se registra dos veces.
            val existing = customers.invoiceByNumber(a.tenantId, o.customerId, number.trim())
            if (existing != null && existing.total.compareTo(o.total) != 0) throw GlConflictException("la factura ${existing.number} ya existe por ${existing.total.toPlainString()} y el pedido suma ${o.total.toPlainString()}")
            val i = existing ?: receivables.registerInvoice(o.customerId, number, date, o.subtotal, o.tax, "SALES_ORDER", id.toString(), revenueAccountCode)
            repo.setInvoice(a.tenantId, id, i.id); log(a, "SO_INVOICED", o, mapOf("invoice" to i.number)); o.copy(invoiceId = i.id)
        }
    }

    suspend fun cancel(id: UUID): SalesOrder {
        val a = actor(ErpPermission.AR_WRITE)
        return uow.inTransaction {
            val o = locked(a, id)
            if ((o.status != SoStatus.QUOTE && o.status != SoStatus.CONFIRMED) || o.invoiceId != null) throw GlConflictException("no se puede anular un pedido entregado o facturado")
            repo.setStatus(a.tenantId, id, SoStatus.CANCELLED); log(a, "SO_CANCELLED", o); o.copy(status = SoStatus.CANCELLED)
        }
    }

    suspend fun orders(status: SoStatus?) = repo.orders(reader(), status)
    suspend fun order(id: UUID) = repo.order(reader(), id, false) ?: throw GlNotFoundException("Pedido no existe")

    /** Existencias frente a lo pendiente, descontando lo comprometido en otros pedidos confirmados. */
    suspend fun availability(id: UUID): List<LineAvailability> {
        val t = reader(); val o = repo.order(t, id, false) ?: throw GlNotFoundException("Pedido no existe")
        val onHand = stock.stock(t, null, null).groupBy { it.itemId }.mapValues { (_, l) -> l.fold(BigDecimal.ZERO) { s, r -> s + r.quantity } }
        val committed = repo.committed(t, id)
        return o.lines.map { LineAvailability(it.lineNo, it.itemId, it.pending, onHand[it.itemId] ?: BigDecimal.ZERO, committed[it.itemId] ?: BigDecimal.ZERO) }
    }
}
