package org.stuvvion.stuverp.core.service.intake

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.intake.SriInvoice
import org.stuvvion.stuverp.core.model.intake.SriInvoiceParser
import org.stuvvion.stuverp.core.model.purchasing.Supplier
import org.stuvvion.stuverp.core.model.purchasing.SupplierBill
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService

data class IntakePreview(val invoice: SriInvoice, val supplierExists: Boolean, val alreadyImported: Boolean, val importable: Boolean)
enum class IntakeStatus { IMPORTED, ALREADY_IMPORTED }
data class IntakeResult(val status: IntakeStatus, val supplier: Supplier, val bill: SupplierBill?, val invoice: SriInvoice)

/**
 * Carga de facturas de compra desde el XML autorizado del SRI: lee proveedor, número, fecha, base e IVA sin digitar.
 * [preview] no escribe nada; [importBill] exige confirmar la cuenta de gasto (decisión contable humana) y solo acepta XML autorizado.
 * El proveedor se crea con su RUC y razón social del XML, con plazo de pago por defecto.
 */
@Service
class PurchaseIntakeService(
    private val access: ErpAccessService,
    private val purchasing: PurchasingService,
    private val uow: HrUnitOfWork,
) {
    suspend fun preview(xml: String): IntakePreview {
        access.require(ErpPermission.PUR_READ)
        val inv = SriInvoiceParser.parse(xml)
        val sup = purchasing.suppliers().firstOrNull { it.ruc == inv.supplierRuc }
        val dup = sup != null && purchasing.bills().any { it.supplierId == sup.id && it.number == inv.number }
        return IntakePreview(inv, sup != null, dup, inv.authorized && !dup && inv.total.compareTo(inv.subtotal + inv.vat) == 0)
    }

    suspend fun importBill(xml: String, expenseAccountCode: String): IntakeResult {
        access.require(ErpPermission.PUR_WRITE)
        val inv = SriInvoiceParser.parse(xml)
        if (!inv.authorized) throw GlValidationException("el comprobante no está autorizado por el SRI")
        if (inv.total.compareTo(inv.subtotal + inv.vat) != 0) throw GlValidationException("el total no cuadra con subtotal + IVA; regístrala manualmente")
        return try {
            uow.inTransaction {
                val sup = purchasing.suppliers().firstOrNull { it.ruc == inv.supplierRuc }
                    ?: try { purchasing.createSupplier(inv.supplierRuc, inv.supplierName.take(200), null) }
                    catch (e: GlConflictException) { purchasing.suppliers().first { it.ruc == inv.supplierRuc } }   // carrera: otro proceso lo creó
                val bill = purchasing.registerBill(sup.id, null, inv.number, inv.issueDate, inv.subtotal, inv.vat, expenseAccountCode)
                IntakeResult(IntakeStatus.IMPORTED, sup, bill, inv)
            }
        } catch (e: GlConflictException) {
            // La factura ya estaba registrada (reintento o carga repetida): no se duplica y no es un error.
            val sup = purchasing.suppliers().firstOrNull { it.ruc == inv.supplierRuc } ?: throw e
            val existing = purchasing.bills().firstOrNull { it.supplierId == sup.id && it.number == inv.number } ?: throw e
            IntakeResult(IntakeStatus.ALREADY_IMPORTED, sup, existing, inv)
        }
    }
}
