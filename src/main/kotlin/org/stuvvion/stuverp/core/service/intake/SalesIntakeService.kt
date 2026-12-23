package org.stuvvion.stuverp.core.service.intake

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.intake.SriInvoice
import org.stuvvion.stuverp.core.model.intake.SriInvoiceParser
import org.stuvvion.stuverp.core.model.receivables.Customer
import org.stuvvion.stuverp.core.model.receivables.SalesInvoice
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.org.OrgRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService

data class SalesIntakePreview(val invoice: SriInvoice, val customerExists: Boolean, val alreadyImported: Boolean, val issuerMatchesEntity: Boolean?, val importable: Boolean)
data class SalesIntakeResult(val status: IntakeStatus, val customer: Customer, val invoice: SalesInvoice, val source: SriInvoice)

/**
 * Carga de facturas EMITIDAS (XML autorizado del SRI, p. ej. el que entrega STUV FACTURACIÓN) a cuentas por cobrar: cliente, número, fecha, base e IVA sin digitar.
 * Idempotente por clave de acceso (origen EINVOICE). Si la organización registró empresas legales, el RUC emisor debe coincidir con una de ellas:
 * evita contabilizar en un cliente del ERP la factura de otra empresa. El preview no escribe.
 */
@Service
class SalesIntakeService(
    private val access: ErpAccessService,
    private val receivables: ReceivablesService,
    private val org: OrgRepositoryPort,
    private val uow: HrUnitOfWork,
) {
    companion object { const val SOURCE = "EINVOICE" }

    private suspend fun issuerMatches(tenantId: java.util.UUID, ruc: String): Boolean? =
        org.entities(tenantId).takeIf { it.isNotEmpty() }?.any { it.active && it.taxId == ruc }

    suspend fun preview(xml: String): SalesIntakePreview {
        val a = access.require(ErpPermission.AR_READ)
        val inv = SriInvoiceParser.parse(xml)
        val match = issuerMatches(a.tenantId, inv.supplierRuc)
        val cust = inv.buyerId?.let { id -> receivables.customers().firstOrNull { it.identification == id } }
        val dup = receivables.invoiceBySource(SOURCE, inv.accessKey) != null
        return SalesIntakePreview(inv, cust != null, dup, match, inv.authorized && !dup && match != false && inv.total.compareTo(inv.subtotal + inv.vat) == 0)
    }

    suspend fun importInvoice(xml: String, revenueAccountCode: String = "4.1"): SalesIntakeResult {
        val a = access.require(ErpPermission.AR_WRITE)
        val inv = SriInvoiceParser.parse(xml)
        if (!inv.authorized) throw GlValidationException("el comprobante no está autorizado por el SRI")
        if (inv.total.compareTo(inv.subtotal + inv.vat) != 0) throw GlValidationException("el total no cuadra con subtotal + IVA; regístrala manualmente")
        if (issuerMatches(a.tenantId, inv.supplierRuc) == false) throw GlValidationException("el RUC emisor ${inv.supplierRuc} no pertenece a ninguna empresa de la organización")
        val id = inv.buyerId ?: throw GlValidationException("el comprobante no trae identificación del comprador")
        val type = inv.buyerIdType ?: throw GlValidationException("el comprobante no trae tipo de identificación del comprador")
        if (type !in setOf("04", "05", "06", "07")) throw GlValidationException("tipo de identificación del comprador no soportado ($type); regístrala manualmente")
        val existing = receivables.invoiceBySource(SOURCE, inv.accessKey)
        if (existing != null) return SalesIntakeResult(IntakeStatus.ALREADY_IMPORTED, receivables.customers().first { it.id == existing.customerId }, existing, inv)
        return uow.inTransaction {
            val cust = receivables.customers().firstOrNull { it.identification == id }
                ?: try { receivables.createCustomer(type, id, (inv.buyerName ?: "Cliente $id").take(200), null) }
                catch (e: GlConflictException) { receivables.customers().first { it.identification == id } }   // carrera: otro proceso lo creó
            // La misma factura pudo registrarse antes desde un pedido o a mano.
            receivables.invoiceByNumber(cust.id, inv.number)?.let {
                if (it.total.compareTo(inv.total) != 0) throw GlConflictException("la factura ${inv.number} ya está registrada por ${it.total.toPlainString()} y el XML suma ${inv.total.toPlainString()}")
                return@inTransaction SalesIntakeResult(IntakeStatus.ALREADY_IMPORTED, cust, it, inv)
            }
            val i = receivables.registerInvoice(cust.id, inv.number, inv.issueDate, inv.subtotal, inv.vat, SOURCE, inv.accessKey, revenueAccountCode)
            SalesIntakeResult(IntakeStatus.IMPORTED, cust, i, inv)
        }
    }
}
