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

data class AtsSaleLine(val idType: String, val identification: String, val customer: String, val documents: Int, val taxableBase: BigDecimal, val vat: BigDecimal)
data class AtsPurchaseLine(val supplierRuc: String, val supplier: String, val documentNumber: String, val establishment: String?, val emissionPoint: String?, val sequential: String?, val date: LocalDate, val taxableBase: BigDecimal, val vat: BigDecimal)
/** Borrador de datos para el ATS. NO es el XML oficial: faltan campos exigidos por el XSD del SRI (sustento, formas de pago, retenciones, autorizaciones). */
data class AtsDraft(val year: Int, val month: Int, val sales: List<AtsSaleLine>, val purchases: List<AtsPurchaseLine>,
    val disclaimer: String = "Borrador con datos reales del período; no es el XML del ATS ni está validado contra el XSD oficial del SRI.")

@Service
class TaxReportService(private val gl: GlService, private val receivables: ReceivablesService, private val purchasing: PurchasingService) {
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

    private fun period(year: Int, month: Int): YearMonth {
        if (year !in 2000..2100 || month !in 1..12) throw GlValidationException("período inválido")
        return YearMonth.of(year, month)
    }
}
