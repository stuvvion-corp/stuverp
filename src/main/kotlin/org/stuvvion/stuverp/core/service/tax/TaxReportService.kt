package org.stuvvion.stuverp.core.service.tax

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/**
 * Resumen mensual de IVA calculado SOLO desde el libro mayor. Es un cuadro de trabajo para el contador: NO es el formulario 104 ni su XML
 * (los casilleros oficiales no están verificados contra la ficha del SRI).
 * impuestoACausar = IVA en ventas − IVA en compras del mes − crédito tributario de meses anteriores − retenciones de IVA recibidas del mes.
 */
data class VatSummary(
    val year: Int, val month: Int, val salesBase: BigDecimal, val vatCollected: BigDecimal, val vatOnPurchases: BigDecimal,
    val previousTaxCredit: BigDecimal, val vatWithheldByCustomers: BigDecimal, val vatPayable: BigDecimal, val taxCreditForNextMonth: BigDecimal, val balanced: Boolean,
    val disclaimer: String = "Cuadro de trabajo calculado desde el mayor; no es el formulario 104 ni sustituye su revisión.",
)

/** Casillero del formulario 104 con su código de concepto (guía del SRI para XML y JSON). */
data class VatBox(val box: String, val concept: String, val description: String, val value: BigDecimal)
/** Valores calculados para revisar y digitar; no es el archivo de carga del formulario. */
data class VatBoxes(val year: Int, val month: Int, val boxes: List<VatBox>, val warnings: List<String>)

data class AtsSaleLine(val idType: String, val identification: String, val customer: String, val documents: Int, val taxableBase: BigDecimal, val vat: BigDecimal)
data class AtsPurchaseLine(val supplierRuc: String, val supplier: String, val documentNumber: String, val establishment: String?, val emissionPoint: String?, val sequential: String?, val date: LocalDate, val taxableBase: BigDecimal, val vat: BigDecimal)
/** Borrador de datos para el ATS. NO es el XML oficial: faltan campos exigidos por el XSD del SRI (sustento, formas de pago, retenciones, autorizaciones). */
data class AtsDraft(val year: Int, val month: Int, val sales: List<AtsSaleLine>, val purchases: List<AtsPurchaseLine>,
    val disclaimer: String = "Borrador con datos reales del período; no es el XML del ATS ni está validado contra el XSD oficial del SRI.")

@Service
class TaxReportService(private val gl: GlService, private val receivables: ReceivablesService, private val purchasing: PurchasingService,
    private val adjustments: org.stuvvion.stuverp.core.service.intake.TaxDocumentService? = null) {
    private val Z = BigDecimal.ZERO

    suspend fun vatSummary(year: Int, month: Int): VatSummary {
        val ym = period(year, month); val from = ym.atDay(1); val to = ym.atEndOfMonth()
        val tb = gl.trialBalance(from, to); val before = gl.trialBalance(null, from.minusDays(1))
        fun mov(code: String, debit: Boolean) = tb.rows.filter { it.code.startsWith(code) }.fold(Z) { s, r -> s + if (debit) r.debit else r.credit }
        val salesBase = tb.rows.filter { it.code.startsWith("4") }.fold(Z) { s, r -> s + r.credit - r.debit }
        val collected = mov("2.1.2.01", false) - mov("2.1.2.01", true)
        val onPurchases = mov("1.1.3.01", true) - mov("1.1.3.01", false)
        val previous = before.rows.filter { it.code == "1.1.3.01" }.fold(Z) { s, r -> s + r.balance }.max(Z)
        val withheld = mov("1.1.3.03", true) - mov("1.1.3.03", false)
        val net = collected - onPurchases - previous - withheld
        return VatSummary(year, month, salesBase, collected, onPurchases, previous, withheld, net.max(Z), (-net).max(Z), tb.balanced)
    }

    suspend fun atsDraft(year: Int, month: Int): AtsDraft {
        val ym = period(year, month)
        val sales = receivables.invoicesBetween(ym.atDay(1), ym.atEndOfMonth())
        val names = receivables.customers().associateBy { it.id }
        val purchases = purchasing.billsBetween(ym.atDay(1), ym.atEndOfMonth())
        val sup = purchasing.suppliers().associateBy { it.id }
        return AtsDraft(year, month,
            sales.groupBy { it.customerId }.mapNotNull { (cid, l) -> names[cid]?.let { c ->
                AtsSaleLine(c.idType, c.identification, c.name, l.size, l.fold(Z) { s, i -> s + i.subtotal }, l.fold(Z) { s, i -> s + i.tax }) } }.sortedBy { it.identification },
            purchases.mapNotNull { b -> sup[b.supplierId]?.let { s ->
                val m = Regex("^([0-9]{3})-([0-9]{3})-([0-9]{9})$").matchEntire(b.number)
                AtsPurchaseLine(s.ruc, s.name, b.number, m?.groupValues?.get(1), m?.groupValues?.get(2), m?.groupValues?.get(3), b.billDate, b.subtotal, b.tax) } })
    }

    /**
     * Casilleros del 104 que el ERP puede calcular desde los comprobantes del mes. No calcula el factor de proporcionalidad ni el impuesto
     * causado: los decide el contador.
     */
    suspend fun vatBoxes(year: Int, month: Int): VatBoxes {
        val ym = period(year, month); val from = ym.atDay(1); val to = ym.atEndOfMonth()
        val sales = receivables.invoicesBetween(from, to); val bills = purchasing.billsBetween(from, to)
        val tax = adjustments?.between(from, to).orEmpty()
        fun notes(sale: Boolean) = tax.filter { it.kind == org.stuvvion.stuverp.core.model.intake.AdjustmentKind.CREDIT_NOTE && (it.arInvoiceId != null) == sale }
        val sNotes = notes(true); val pNotes = notes(false)
        val sTaxed = sales.filter { it.tax.signum() > 0 }; val sZero = sales.filter { it.tax.signum() == 0 }
        val pTaxed = bills.filter { it.tax.signum() > 0 }; val pZero = bills.filter { it.tax.signum() == 0 }
        fun sum(values: List<BigDecimal>) = values.fold(Z) { s, v -> s + v }
        val gs = sum(sTaxed.map { it.subtotal }); val gsNet = gs - sum(sNotes.filter { it.vat.signum() > 0 }.map { it.amount })
        val zs = sum(sZero.map { it.subtotal }); val zsNet = zs - sum(sNotes.filter { it.vat.signum() == 0 }.map { it.amount })
        val vat = sum(sTaxed.map { it.tax }) - sum(sNotes.map { it.vat })
        val gp = sum(pTaxed.map { it.subtotal }); val gpNet = gp - sum(pNotes.filter { it.vat.signum() > 0 }.map { it.amount })
        val zp = sum(pZero.map { it.subtotal }); val zpNet = zp - sum(pNotes.filter { it.vat.signum() == 0 }.map { it.amount })
        val vatP = sum(pTaxed.map { it.tax }) - sum(pNotes.map { it.vat })
        val withheld = sum(tax.filter { it.kind == org.stuvvion.stuverp.core.model.intake.AdjustmentKind.WITHHOLDING && it.arInvoiceId != null }.map { it.vat })
        val boxes = listOf(
            VatBox("401", "450", "Ventas locales gravadas (bruto)", gs), VatBox("411", "460", "Ventas locales gravadas (neto)", gsNet),
            VatBox("421", "470", "Impuesto generado", vat), VatBox("403", "570", "Ventas 0 % sin derecho a crédito (bruto)", zs),
            VatBox("413", "580", "Ventas 0 % sin derecho a crédito (neto)", zsNet), VatBox("409", "860", "Total ventas (bruto)", gs + zs),
            VatBox("419", "870", "Total ventas (neto)", gsNet + zsNet), VatBox("429", "880", "Total impuesto generado", vat),
            VatBox("500", "1270", "Adquisiciones gravadas con crédito tributario (bruto)", gp), VatBox("510", "1280", "Adquisiciones gravadas (neto)", gpNet),
            VatBox("520", "1290", "Impuesto en adquisiciones", vatP), VatBox("507", "1720", "Adquisiciones 0 % (bruto)", zp),
            VatBox("517", "1730", "Adquisiciones 0 % (neto)", zpNet), VatBox("509", "1780", "Total adquisiciones (bruto)", gp + zp),
            VatBox("519", "1790", "Total adquisiciones (neto)", gpNet + zpNet), VatBox("529", "1800", "Total impuesto en adquisiciones", vatP),
            VatBox("609", "2200", "Retenciones de IVA que le efectuaron", withheld),
        )
        return VatBoxes(year, month, boxes, listOf(
            "Clasifica por factura: con IVA es gravada y sin IVA es 0 %. Revise facturas con tarifas mezcladas, ventas 0 % con derecho a crédito (405), activos fijos (501) y exportaciones.",
            "No calcula el factor de proporcionalidad (563), el crédito tributario aplicable (564) ni el impuesto a pagar."))
    }

    private fun period(year: Int, month: Int): YearMonth {
        if (year !in 2000..2100 || month !in 1..12) throw GlValidationException("período inválido")
        return YearMonth.of(year, month)
    }
}
