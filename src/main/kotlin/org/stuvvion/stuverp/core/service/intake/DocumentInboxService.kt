package org.stuvvion.stuverp.core.service.intake

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlForbiddenException
import org.stuvvion.stuverp.core.model.gl.GlNotFoundException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.intake.SriInvoiceParser
import org.stuvvion.stuverp.core.port.output.intake.*
import org.stuvvion.stuverp.core.port.output.org.OrgRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.util.UUID

data class InboxItem(val fileName: String, val xml: String)
data class InboxOutcome(val fileName: String, val kind: InboxKind, val status: InboxStatus, val detail: String?, val documentNumber: String?)

/**
 * Bandeja única de documentos: recibe varios XML autorizados del SRI (facturas, notas de crédito y retenciones) y decide por sí sola si son ventas o compras comparando el RUC del emisor y del
 * comprador con las empresas legales de la organización. No adivina: sin empresas registradas, o si el RUC no coincide con ninguna, queda NEEDS_REVIEW.
 * Un archivo idéntico (SHA-256) ya importado no se reprocesa. Cada archivo es independiente: un error en uno no detiene los demás ni se oculta.
 * Los permisos los exigen los servicios de ventas (AR_WRITE) y compras (PUR_WRITE).
 */
@Service
class DocumentInboxService(
    private val access: ErpAccessService,
    private val sales: SalesIntakeService,
    private val purchases: PurchaseIntakeService,
    private val adjustments: TaxDocumentService,
    private val org: OrgRepositoryPort,
    private val inbox: InboxRepositoryPort,
    @Qualifier("glClock") private val clock: Clock,
) {
    companion object { const val MAX_ITEMS = 50 }

    suspend fun process(items: List<InboxItem>, expenseAccountCode: String = "5.2.6", revenueAccountCode: String = "4.1"): List<InboxOutcome> {
        val me = access.myAccess()
        if (items.isEmpty() || items.size > MAX_ITEMS) throw GlValidationException("envíe entre 1 y $MAX_ITEMS archivos")
        val taxIds = org.entities(me.tenantId).filter { it.active }.map { it.taxId }.toSet()
        return items.map { item ->
            val name = item.fileName.trim().take(200).ifEmpty { "sin-nombre" }
            val sha = sha256(item.xml)
            val prior = inbox.importedBySha(me.tenantId, sha)
            val outcome = if (prior != null) InboxOutcome(name, prior.kind, InboxStatus.DUPLICATE_FILE, "ya importado como ${prior.fileName}", null)
            else runCatching { handle(name, item.xml, taxIds, expenseAccountCode, revenueAccountCode) }.getOrElse { e ->
                when (e) {
                    is GlValidationException, is GlForbiddenException, is GlConflictException, is GlNotFoundException -> InboxOutcome(name, InboxKind.UNKNOWN, InboxStatus.FAILED, e.message?.take(300), null)
                    else -> throw e
                }
            }
            inbox.insert(InboxEntry(UUID.randomUUID(), me.tenantId, sha, name, outcome.kind, outcome.status, outcome.detail, me.userId, Instant.now(clock)))
            outcome
        }
    }

    private suspend fun handle(name: String, xml: String, taxIds: Set<String>, expense: String, revenue: String): InboxOutcome {
        when (SriInvoiceParser.kindOf(xml)) {
            "notaCredito" -> return adjusted(name, InboxKind.CREDIT_NOTE, adjustments.importCreditNote(xml, revenue, expense))
            "comprobanteRetencion" -> return adjusted(name, InboxKind.WITHHOLDING, adjustments.importWithholding(xml))
        }
        val inv = SriInvoiceParser.parse(xml)
        if (taxIds.isEmpty()) return InboxOutcome(name, InboxKind.UNKNOWN, InboxStatus.NEEDS_REVIEW, "registre las empresas legales de la organización para clasificar automáticamente", inv.number)
        val issuerIsOurs = inv.supplierRuc in taxIds; val buyerIsOurs = inv.buyerId != null && inv.buyerId in taxIds
        return when {
            issuerIsOurs && !buyerIsOurs -> sales.importInvoice(xml, revenue).let { InboxOutcome(name, InboxKind.SALES_INVOICE, if (it.status == IntakeStatus.IMPORTED) InboxStatus.IMPORTED else InboxStatus.ALREADY_IMPORTED, null, inv.number) }
            buyerIsOurs && !issuerIsOurs -> purchases.importBill(xml, expense).let { InboxOutcome(name, InboxKind.PURCHASE_INVOICE, if (it.status == IntakeStatus.IMPORTED) InboxStatus.IMPORTED else InboxStatus.ALREADY_IMPORTED, null, inv.number) }
            issuerIsOurs && buyerIsOurs -> InboxOutcome(name, InboxKind.UNKNOWN, InboxStatus.NEEDS_REVIEW, "emisor y comprador son empresas de la organización (intercompañía): revisar", inv.number)
            else -> InboxOutcome(name, InboxKind.UNKNOWN, InboxStatus.NEEDS_REVIEW, "ni el emisor ni el comprador coinciden con una empresa de la organización", inv.number)
        }
    }

    private fun adjusted(name: String, kind: InboxKind, r: TaxDocumentResult) =
        InboxOutcome(name, kind, if (r.status == IntakeStatus.IMPORTED) InboxStatus.IMPORTED else InboxStatus.ALREADY_IMPORTED, "aplicada a ${r.adjustments.joinToString { it.invoiceNumber }}".take(300), r.number)

    suspend fun recent(status: InboxStatus?, limit: Int = 100): List<InboxEntry> {
        val me = access.myAccess()
        if ("AR_READ" !in me.permissions && "PUR_READ" !in me.permissions) throw GlForbiddenException("Permiso requerido: AR_READ o PUR_READ")
        return inbox.recent(me.tenantId, status, limit.coerceIn(1, 200))
    }

    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
