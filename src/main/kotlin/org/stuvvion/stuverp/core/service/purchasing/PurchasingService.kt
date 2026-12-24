package org.stuvvion.stuverp.core.service.purchasing

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.purchasing.*
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.purchasing.PurchasingRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class NewPoLine(val itemId: UUID, val quantity: BigDecimal, val unitCost: BigDecimal)
data class ReceiptLine(val lineNo: Int, val quantity: BigDecimal, val lots: List<org.stuvvion.stuverp.core.model.inventory.LotQuantity> = emptyList())

private const val AP = "2.1.1.01"; private const val VAT_IN = "1.1.3.01"; private const val PPV = "5.1"; private const val DEFAULT_BANK = "1.1.1.02"
private val CODE = Regex("^[0-9.]{1,20}$")

/**
 * Compras → recepción → factura de proveedor → pago, con separación de funciones por permiso (PUR_WRITE crea, PUR_APPROVE aprueba y el
 * aprobador debe ser otra persona, PUR_RECEIVE recibe, PUR_PAY paga). La recepción entra al kardex (inventario genera Dr Inventario / Cr Proveedores);
 * la factura asienta IVA y la variación de precio contra costo de ventas (5.1); el pago asienta Dr Proveedores / Cr banco.
 * Sin plan de cuentas no se asienta (los documentos igual quedan registrados). Cada documento se bloquea FOR UPDATE: sin dobles recepciones/pagos concurrentes.
 */
@Service
class PurchasingService(
    private val access: ErpAccessService,
    private val repo: PurchasingRepositoryPort,
    private val inventory: InventoryService,
    private val gl: GlService,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
    private val approvals: org.stuvvion.stuverp.core.port.output.approval.ApprovalGate,
) {
    private data class Actor(val userId: UUID, val tenantId: UUID)
    private suspend fun actor(p: ErpPermission): Actor = access.require(p).let { Actor(it.userId, it.tenantId) }
    private suspend fun log(a: Actor, action: String, type: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), a.tenantId, a.userId, action, type, id, null, after, Instant.now()))

    // ---------------- Proveedores ----------------
    suspend fun createSupplier(ruc: String, name: String, email: String?, paymentDays: Int = 30): Supplier {
        val a = actor(ErpPermission.PUR_WRITE); val r = ruc.trim(); val n = name.trim(); val e = email?.trim()?.takeIf { it.isNotEmpty() }
        PurRules.validateSupplier(r, n, e, paymentDays)
        return uow.inTransaction {
            val s = Supplier(UUID.randomUUID(), a.tenantId, r, n, e, paymentDays, true)
            if (!repo.insertSupplier(s)) throw GlConflictException("Ya existe un proveedor con RUC $r")
            log(a, "PUR_SUPPLIER_CREATED", "PUR_SUPPLIER", s.id, mapOf("ruc" to r)); s
        }
    }
    suspend fun suppliers() = repo.suppliers(actor(ErpPermission.PUR_READ).tenantId)

    // ---------------- Órdenes de compra ----------------
    suspend fun createOrder(supplierId: UUID, date: LocalDate, lines: List<NewPoLine>): PurchaseOrder {
        val a = actor(ErpPermission.PUR_WRITE)
        if (lines.isEmpty() || lines.size > 200) throw GlValidationException("la orden requiere entre 1 y 200 líneas")
        val sup = repo.supplier(a.tenantId, supplierId) ?: throw GlNotFoundException("Proveedor no existe")
        if (!sup.active) throw GlValidationException("el proveedor está inactivo")
        val known = inventory.items(false).map { it.id }.toSet()
        lines.forEachIndexed { i, l ->
            if (l.itemId !in known) throw GlValidationException("línea ${i + 1}: ítem inexistente o inactivo")
            if (l.quantity.signum() <= 0 || l.quantity.scale() > 3 || l.quantity >= BigDecimal("1000000000")) throw GlValidationException("línea ${i + 1}: cantidad inválida")
            if (l.unitCost.signum() < 0 || l.unitCost.scale() > 4 || l.unitCost >= BigDecimal("1000000000")) throw GlValidationException("línea ${i + 1}: costo inválido")
        }
        if (date.year < 2000 || date.isAfter(LocalDate.now().plusDays(31))) throw GlValidationException("fecha fuera de rango")
        return uow.inTransaction {
            val po = PurchaseOrder(UUID.randomUUID(), a.tenantId, repo.nextOrderNumber(a.tenantId), supplierId, date, PoStatus.DRAFT, a.userId, null, BigDecimal.ZERO.setScale(2),
                lines.mapIndexed { i, l -> PoLine(i + 1, l.itemId, l.quantity.setScale(3), l.unitCost.setScale(4), BigDecimal.ZERO.setScale(3)) })
            repo.insertOrder(po); log(a, "PUR_ORDER_CREATED", "PUR_ORDER", po.id, mapOf("number" to po.number, "total" to po.total.toPlainString())); po
        }
    }

    /** Aprueba una orden en borrador. El aprobador debe ser distinto de quien la creó (también lo exige un CHECK en la BD). */
    suspend fun approve(id: UUID): PurchaseOrder {
        val a = actor(ErpPermission.PUR_APPROVE)
        return uow.inTransaction {
            val po = repo.order(a.tenantId, id, true) ?: throw GlNotFoundException("Orden no existe")
            if (po.status != PoStatus.DRAFT) throw GlConflictException("solo se aprueban órdenes en borrador (actual: ${po.status})")
            if (po.createdBy == a.userId) throw GlForbiddenException("quien creó la orden no puede aprobarla")
            approvals.requireApproved(a.tenantId, "PURCHASE_ORDER", id, po.total)
            repo.setOrderStatus(a.tenantId, id, PoStatus.APPROVED, a.userId)
            log(a, "PUR_ORDER_APPROVED", "PUR_ORDER", id, mapOf("number" to po.number)); po.copy(status = PoStatus.APPROVED, approvedBy = a.userId)
        }
    }

    suspend fun cancel(id: UUID): PurchaseOrder {
        val a = actor(ErpPermission.PUR_WRITE)
        return uow.inTransaction {
            val po = repo.order(a.tenantId, id, true) ?: throw GlNotFoundException("Orden no existe")
            if (po.status != PoStatus.DRAFT && po.status != PoStatus.APPROVED) throw GlConflictException("no se puede anular una orden ${po.status}")
            repo.setOrderStatus(a.tenantId, id, PoStatus.CANCELLED, po.approvedBy)
            log(a, "PUR_ORDER_CANCELLED", "PUR_ORDER", id, mapOf("number" to po.number)); po.copy(status = PoStatus.CANCELLED)
        }
    }

    suspend fun orders(status: PoStatus? = null) = repo.orders(actor(ErpPermission.PUR_READ).tenantId, status)
    suspend fun order(id: UUID) = repo.order(actor(ErpPermission.PUR_READ).tenantId, id, false) ?: throw GlNotFoundException("Orden no existe")

    /** Recepción (total o parcial). [ref] identifica la recepción: reenviarla no duplica kardex ni asientos. */
    suspend fun receive(orderId: UUID, ref: String, warehouseId: UUID, date: LocalDate, lines: List<ReceiptLine>): PurchaseOrder {
        val a = actor(ErpPermission.PUR_RECEIVE)
        val r = ref.trim(); if (r.isEmpty() || r.length > 60) throw GlValidationException("referencia de recepción obligatoria (máx. 60)")
        if (lines.isEmpty() || lines.map { it.lineNo }.toSet().size != lines.size) throw GlValidationException("líneas de recepción vacías o repetidas")
        return uow.inTransaction {
            val po = repo.order(a.tenantId, orderId, true) ?: throw GlNotFoundException("Orden no existe")
            if (!repo.registerReceipt(a.tenantId, orderId, r)) return@inTransaction po           // reintento idempotente
            if (po.status != PoStatus.APPROVED && po.status != PoStatus.PARTIAL) throw GlConflictException("la orden ${po.number} está ${po.status}: no admite recepciones")
            val byNo = po.lines.associateBy { it.lineNo }
            lines.forEach { rl ->
                val l = byNo[rl.lineNo] ?: throw GlValidationException("línea ${rl.lineNo} no existe en la orden")
                if (rl.quantity.signum() <= 0 || rl.quantity.scale() > 3) throw GlValidationException("línea ${rl.lineNo}: cantidad inválida")
                if (rl.quantity > l.pending) throw GlConflictException("línea ${rl.lineNo}: se recibe ${rl.quantity.toPlainString()} y solo hay ${l.pending.toPlainString()} pendiente")
            }
            lines.forEach { rl ->
                val l = byNo.getValue(rl.lineNo)
                inventory.receive(l.itemId, warehouseId, rl.quantity, l.unitCost, date, "OC-${po.number}", "PURCHASE", "po:$orderId:$r:${rl.lineNo}", lotLines = rl.lots)
                repo.addReceived(orderId, rl.lineNo, rl.quantity)
            }
            val done = po.lines.all { l -> (l.pending - (lines.firstOrNull { it.lineNo == l.lineNo }?.quantity ?: BigDecimal.ZERO)).signum() == 0 }
            val next = if (done) PoStatus.RECEIVED else PoStatus.PARTIAL
            repo.setOrderStatus(a.tenantId, orderId, next, po.approvedBy)
            log(a, "PUR_ORDER_RECEIVED", "PUR_ORDER", orderId, mapOf("number" to po.number, "ref" to r, "status" to next.name))
            repo.order(a.tenantId, orderId, false)!!
        }
    }

    // ---------------- Facturas de proveedor y pagos ----------------
    /**
     * Registra la factura del proveedor. Con orden: la variación (factura − recibido sin facturar) va a 5.1; sin orden se exige [expenseAccountCode]
     * (servicios/gastos). El IVA va a 1.1.3.01. Vence en `fecha + días de pago` del proveedor.
     */
    suspend fun registerBill(supplierId: UUID, orderId: UUID?, number: String, billDate: LocalDate, subtotal: BigDecimal, tax: BigDecimal, expenseAccountCode: String? = null): SupplierBill {
        val a = actor(ErpPermission.PUR_WRITE)
        val num = number.trim(); if (num.isEmpty() || num.length > 40) throw GlValidationException("número de factura inválido")
        val sub = PurRules.money(subtotal, "subtotal"); val iva = PurRules.money(tax, "IVA")
        if (sub.signum() == 0) throw GlValidationException("el subtotal debe ser mayor a cero")
        if (orderId == null && (expenseAccountCode == null || !CODE.matches(expenseAccountCode))) throw GlValidationException("sin orden de compra se requiere la cuenta de gasto")
        if (billDate.year < 2000 || billDate.isAfter(LocalDate.now().plusDays(31))) throw GlValidationException("fecha fuera de rango")
        val sup = repo.supplier(a.tenantId, supplierId) ?: throw GlNotFoundException("Proveedor no existe")
        return uow.inTransaction {
            var variance = BigDecimal.ZERO.setScale(2)
            if (orderId != null) {
                val po = repo.order(a.tenantId, orderId, true) ?: throw GlNotFoundException("Orden no existe")
                if (po.supplierId != supplierId) throw GlValidationException("la orden no pertenece a ese proveedor")
                val unbilled = po.receivedValue - po.billedSubtotal
                if (po.receivedValue.signum() == 0 || unbilled.signum() <= 0) throw GlConflictException("la orden no tiene mercadería recibida pendiente de facturar")
                variance = sub - unbilled
                repo.addBilled(orderId, sub)
            }
            val b = SupplierBill(UUID.randomUUID(), a.tenantId, supplierId, orderId, num, billDate, billDate.plusDays(sup.paymentDays.toLong()), sub, iva, BigDecimal.ZERO.setScale(2), a.userId)
            if (!repo.insertBill(b)) throw GlConflictException("La factura $num de ese proveedor ya está registrada")
            val lines = mutableListOf<Pair<String, BigDecimal>>()                      // (cuenta, monto firmado: + débito / − crédito)
            if (iva.signum() > 0) lines += VAT_IN to iva
            if (orderId != null) { if (variance.signum() != 0) lines += PPV to variance; lines += AP to -(iva + variance) }
            else { lines += expenseAccountCode!! to sub; lines += AP to -(sub + iva) }
            post("Factura proveedor ${sup.name} $num", "PURBILL", b.id, billDate, lines)
            log(a, "PUR_BILL_REGISTERED", "PUR_BILL", b.id, mapOf("number" to num, "total" to b.total.toPlainString())); b
        }
    }

    suspend fun pay(billId: UUID, amount: BigDecimal, date: LocalDate, bankAccountCode: String = DEFAULT_BANK, reference: String? = null): SupplierBill {
        val a = actor(ErpPermission.PUR_PAY)
        val amt = PurRules.money(amount, "monto"); if (amt.signum() == 0) throw GlValidationException("el monto debe ser mayor a cero")
        if (!CODE.matches(bankAccountCode)) throw GlValidationException("cuenta de banco inválida")
        val ref = reference?.trim()?.takeIf { it.isNotEmpty() }?.also { if (it.length > 100) throw GlValidationException("referencia demasiado larga") }
        if (date.year < 2000 || date.isAfter(LocalDate.now().plusDays(31))) throw GlValidationException("fecha fuera de rango")
        return uow.inTransaction {
            val b = repo.bill(a.tenantId, billId, true) ?: throw GlNotFoundException("Factura no existe")
            if (amt > b.outstanding) throw GlConflictException("el pago ${amt.toPlainString()} excede el saldo ${b.outstanding.toPlainString()}")
            val p = SupplierPayment(UUID.randomUUID(), a.tenantId, billId, amt, date, ref, a.userId)
            repo.insertPayment(p); repo.setBillPaid(a.tenantId, billId, b.paid + amt)
            post("Pago factura ${b.number}", "PURPAY", p.id, date, listOf(AP to amt, bankAccountCode to -amt))
            log(a, "PUR_BILL_PAID", "PUR_BILL", billId, mapOf("amount" to amt.toPlainString()))
            b.copy(paid = b.paid + amt)
        }
    }

    suspend fun bills(openOnly: Boolean = false) = repo.bills(actor(ErpPermission.PUR_READ).tenantId, openOnly)

    suspend fun billByNumber(supplierId: UUID, number: String) = repo.billByNumber(actor(ErpPermission.PUR_READ).tenantId, supplierId, number)

    /** Facturas de proveedor del período (PUR_READ), para reportes tributarios. */
    suspend fun billsBetween(from: LocalDate, to: LocalDate) = repo.billsBetween(actor(ErpPermission.PUR_READ).tenantId, from, to)

    /** Antigüedad de saldos por proveedor a una fecha. */
    suspend fun aging(asOf: LocalDate): List<AgingRow> {
        val t = actor(ErpPermission.PUR_READ).tenantId
        return PurRules.aging(asOf, repo.bills(t, true), repo.suppliers(t).associate { it.id to it.name })
    }

    private suspend fun post(desc: String, source: String, ref: UUID, date: LocalDate, signed: List<Pair<String, BigDecimal>>) {
        val z = BigDecimal.ZERO
        val lines = signed.filter { it.second.signum() != 0 }.map { (c, v) -> c to (if (v.signum() > 0) v to z else z to v.negate()) }
        if (lines.size >= 2) gl.postAutomatic(date, desc, source, ref.toString(), lines)
    }
}
