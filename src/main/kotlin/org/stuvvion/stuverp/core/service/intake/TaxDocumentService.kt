package org.stuvvion.stuverp.core.service.intake

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpActor
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlForbiddenException
import org.stuvvion.stuverp.core.model.gl.GlNotFoundException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.intake.*
import org.stuvvion.stuverp.core.model.receivables.ArRules
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.intake.TaxAdjustmentRepositoryPort
import org.stuvvion.stuverp.core.port.output.org.OrgRepositoryPort
import org.stuvvion.stuverp.core.port.output.purchasing.PurchasingRepositoryPort
import org.stuvvion.stuverp.core.port.output.receivables.ReceivablesRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.gl.GlService
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class TaxDocumentResult(val status: IntakeStatus, val number: String, val adjustments: List<TaxAdjustment>)

/**
 * Aplica notas de crédito y retenciones del SRI a la factura que citan y las contabiliza. El lado (venta o compra) sale del RUC de las empresas legales.
 *
 * | Documento | Venta (nuestra factura) | Compra (factura del proveedor) |
 * |---|---|---|
 * | Nota de crédito | Dr ingreso + IVA ventas / Cr Clientes | Dr Proveedores / Cr gasto + IVA compras |
 * | Retención | Dr crédito tributario / Cr Clientes | Dr Proveedores / Cr retenciones por pagar |
 *
 * Todo o nada por comprobante e idempotente por clave de acceso. Nunca deja un saldo negativo: si la factura ya está pagada se rechaza y se trata a mano.
 * La retención de un cliente liquida cartera, por eso exige AR_COLLECT (quien factura no cobra).
 */
@Service
class TaxDocumentService(
    private val access: ErpAccessService,
    private val org: OrgRepositoryPort,
    private val sales: ReceivablesRepositoryPort,
    private val purchases: PurchasingRepositoryPort,
    private val repo: TaxAdjustmentRepositoryPort,
    private val gl: GlService,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private companion object {
        const val AR = "1.1.2.01"; const val AP = "2.1.1.01"; const val VAT_OUT = "2.1.2.01"; const val VAT_IN = "1.1.3.01"
        const val WH_INCOME_IN = "1.1.3.02"; const val WH_VAT_IN = "1.1.3.03"; const val WH_INCOME_OUT = "2.1.2.02"; const val WH_VAT_OUT = "2.1.2.03"
        val CODE = Regex("^[0-9.]{1,20}$")
    }

    /** Valor aplicado a una factura y sus cuentas; la contrapartida es Clientes o Proveedores. */
    private data class Item(val invoiceNumber: String, val amount: BigDecimal, val vat: BigDecimal, val amountAccount: String, val vatAccount: String)

    suspend fun importCreditNote(xml: String, revenueAccountCode: String = "4.1", expenseAccountCode: String = "5.2.6"): TaxDocumentResult {
        if (!CODE.matches(revenueAccountCode) || !CODE.matches(expenseAccountCode)) throw GlValidationException("cuenta contable inválida")
        val d = SriInvoiceParser.parseCreditNote(xml)
        requireAuthorized(d.authorized)
        if (d.total.compareTo(d.subtotal + d.vat) != 0) throw GlValidationException("el valor de la nota de crédito no cuadra con subtotal + IVA; regístrela manualmente")
        val issued = side(ours = d.issuerRuc, theirs = d.buyerId)
        val a = access.require(if (issued) ErpPermission.AR_WRITE else ErpPermission.PUR_WRITE)
        val item = if (issued) Item(d.invoiceNumber, d.subtotal, d.vat, revenueAccountCode, VAT_OUT) else Item(d.invoiceNumber, d.subtotal, d.vat, expenseAccountCode, VAT_IN)
        return apply(a, AdjustmentKind.CREDIT_NOTE, issued, if (issued) d.buyerId else d.issuerRuc, d.number, d.accessKey, d.issueDate, listOf(item))
    }

    suspend fun importWithholding(xml: String): TaxDocumentResult {
        val d = SriInvoiceParser.parseWithholding(xml)
        requireAuthorized(d.authorized)
        val sale = side(ours = d.subjectId, theirs = d.issuerRuc)                       // nos retienen: la factura es nuestra venta
        val a = access.require(if (sale) ErpPermission.AR_COLLECT else ErpPermission.PUR_WRITE)
        val items = d.invoices.filter { (it.income + it.vat).signum() != 0 }.map { Item(it.invoiceNumber, it.income, it.vat, if (sale) WH_INCOME_IN else WH_INCOME_OUT, if (sale) WH_VAT_IN else WH_VAT_OUT) }
        if (items.isEmpty()) throw GlValidationException("la retención no tiene valores retenidos: no hay nada que contabilizar")
        return apply(a, AdjustmentKind.WITHHOLDING, sale, if (sale) d.issuerRuc else d.subjectId, d.number, d.accessKey, d.issueDate, items)
    }

    suspend fun between(from: LocalDate, to: LocalDate): List<TaxAdjustment> {
        val me = access.myAccess(); val ar = ErpPermission.AR_READ.name in me.permissions; val ap = ErpPermission.PUR_READ.name in me.permissions
        if (!ar && !ap) throw GlForbiddenException("Permiso requerido: AR_READ o PUR_READ")
        if (to.isBefore(from) || from.plusYears(1).isBefore(to)) throw GlValidationException("rango de fechas inválido (máximo un año)")
        return repo.between(me.tenantId, from, to).filter { if (it.arInvoiceId != null) ar else ap }
    }

    private fun requireAuthorized(ok: Boolean) { if (!ok) throw GlValidationException("el comprobante no está autorizado por el SRI") }

    /** true si [ours] es una empresa de la organización (venta); false si lo es [theirs] (compra). */
    private suspend fun side(ours: String, theirs: String): Boolean {
        val ids = org.entities(access.myAccess().tenantId).filter { it.active }.map { it.taxId }.toSet()
        if (ids.isEmpty()) throw GlValidationException("registre las empresas legales de la organización para importar este documento")
        return when {
            ours in ids && theirs in ids -> throw GlValidationException("documento entre empresas de la organización (intercompañía): revíselo manualmente")
            ours in ids -> true
            theirs in ids -> false
            else -> throw GlValidationException("el documento no corresponde a ninguna empresa de la organización")
        }
    }

    private suspend fun apply(a: ErpActor, kind: AdjustmentKind, sale: Boolean, partyId: String, number: String, key: String, date: LocalDate, items: List<Item>): TaxDocumentResult = uow.inTransaction {
        repo.byAccessKey(a.tenantId, key).takeIf { it.isNotEmpty() }?.let { return@inTransaction TaxDocumentResult(IntakeStatus.ALREADY_IMPORTED, number, it) }
        val done = mutableListOf<TaxAdjustment>()
        for (it in items.sortedBy { i -> i.invoiceNumber }) {                                                        // orden fijo de bloqueo: evita interbloqueos
            val amount = ArRules.money(it.amount, "valor"); val vat = ArRules.money(it.vat, "IVA"); val total = amount + vat
            if (total.signum() == 0) throw GlValidationException("el documento no tiene valor")
            val targetId = if (sale) invoiceId(a.tenantId, partyId, it.invoiceNumber) else billId(a.tenantId, partyId, it.invoiceNumber)
            // El bloqueo de la factura serializa importaciones simultáneas del mismo comprobante.
            val outstanding: BigDecimal; val settle: suspend () -> Unit
            if (sale) { val i = sales.invoice(a.tenantId, targetId, true)!!; outstanding = i.outstanding; settle = { sales.setInvoicePaid(a.tenantId, i.id, i.paid + total) } }
            else { val b = purchases.bill(a.tenantId, targetId, true)!!; outstanding = b.outstanding; settle = { purchases.setBillPaid(a.tenantId, b.id, b.paid + total) } }
            val adj = TaxAdjustment(UUID.randomUUID(), a.tenantId, kind, targetId.takeIf { _ -> sale }, targetId.takeIf { _ -> !sale }, it.invoiceNumber, number, key, date, amount, vat, a.userId)
            if (!repo.insert(adj)) return@inTransaction TaxDocumentResult(IntakeStatus.ALREADY_IMPORTED, number, repo.byAccessKey(a.tenantId, key))
            if (total > outstanding) throw GlConflictException("el documento (${total.toPlainString()}) excede el saldo de la factura ${it.invoiceNumber} (${outstanding.toPlainString()}): regístrelo manualmente")
            settle()
            val z = BigDecimal.ZERO; val control = if (sale) AR else AP
            val parts = listOf(it.amountAccount to amount, it.vatAccount to vat).filter { p -> p.second.signum() > 0 }
            val lines = if (sale) parts.map { (c, v) -> c to (v to z) } + (control to (z to total)) else listOf(control to (total to z)) + parts.map { (c, v) -> c to (z to v) }
            gl.postAutomatic(date, "${if (kind == AdjustmentKind.CREDIT_NOTE) "Nota de crédito" else "Retención"} $number factura ${it.invoiceNumber}", "TAXADJ", adj.id.toString(), lines)
            audit.record(HrAuditEvent(UUID.randomUUID(), a.tenantId, a.userId, "TAX_${kind.name}_APPLIED", if (sale) "AR_INVOICE" else "PUR_BILL", targetId, null,
                mapOf("number" to number, "invoice" to it.invoiceNumber, "total" to total.toPlainString()), Instant.now()))
            done += adj
        }
        TaxDocumentResult(IntakeStatus.IMPORTED, number, done)
    }

    /** Una persona natural pudo registrarse con su cédula y retener con su RUC (cédula + 001): se aceptan ambas. */
    private fun sameParty(id: String, partyId: String) = id == partyId || (partyId.length == 13 && id == partyId.take(10)) || (partyId.length == 10 && id.length == 13 && id.take(10) == partyId)

    private suspend fun invoiceId(t: UUID, partyId: String, number: String): UUID =
        sales.customers(t).filter { sameParty(it.identification, partyId) }.firstNotNullOfOrNull { sales.invoiceByNumber(t, it.id, number) }?.id
            ?: throw GlNotFoundException("la factura de venta $number del cliente $partyId no está registrada: impórtela primero")
    private suspend fun billId(t: UUID, partyId: String, number: String): UUID =
        purchases.suppliers(t).filter { sameParty(it.ruc, partyId) }.firstNotNullOfOrNull { purchases.billByNumber(t, it.id, number) }?.id
            ?: throw GlNotFoundException("la factura $number del proveedor $partyId no está registrada: impórtela primero")
}
