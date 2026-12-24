package org.stuvvion.stuverp.core.service.tax

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlNotFoundException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.intake.AdjustmentKind
import org.stuvvion.stuverp.core.model.purchasing.PurchaseAtsData
import org.stuvvion.stuverp.core.model.purchasing.SupplierBill
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.org.OrgRepositoryPort
import org.stuvvion.stuverp.core.port.output.purchasing.AtsDataPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.intake.TaxDocumentService
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import java.io.StringReader
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID
import javax.xml.XMLConstants
import javax.xml.transform.stream.StreamSource
import javax.xml.validation.SchemaFactory

/**
 * [emission]: E electrónica o F física. [establishments]: códigos de los establecimientos activos del RUC.
 * [relatedCustomers]: identificaciones de clientes relacionados. [zeroRatedSales]: base 0 % de las facturas que mezclan tarifas.
 */
data class AtsRequest(
    val ruc: String,
    val emission: String = "E",
    val establishments: List<String> = listOf("001"),
    val relatedCustomers: Set<String> = emptySet(),
    val zeroRatedSales: Map<String, BigDecimal> = emptyMap(),
)

data class AtsFile(val fileName: String, val content: String, val purchases: Int, val saleLines: Int, val warnings: List<String>)

/**
 * XML del Anexo Transaccional Simplificado, en el orden del esquema oficial at.xsd del SRI (incluido en resources/sri) y validado contra él antes
 * de entregarlo. Se genera el archivo; una persona lo revisa y lo sube al SRI. No genera si a alguna compra del mes le faltan datos.
 */
@Service
class AtsService(
    private val access: ErpAccessService,
    private val purchasing: PurchasingService,
    private val receivables: ReceivablesService,
    private val adjustments: TaxDocumentService,
    private val data: AtsDataPort,
    private val org: OrgRepositoryPort,
    private val audit: HrAuditPort,
) {
    private val date = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    private val schema by lazy {
        SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI)
            .newSchema(StreamSource(checkNotNull(javaClass.getResourceAsStream("/sri/ats.xsd"))))
    }

    /** Guarda los datos del ATS de una factura de compra; las bases deben sumar su subtotal. */
    suspend fun savePurchaseData(billId: UUID, billDate: LocalDate, d: PurchaseAtsData) {
        val a = access.require(ErpPermission.PUR_WRITE)
        val bill = purchasing.billsBetween(billDate, billDate).firstOrNull { it.id == billId } ?: throw GlNotFoundException("Factura de compra no existe en esa fecha")
        fun check(ok: Boolean, what: String) { if (!ok) throw GlValidationException(what) }
        check(Regex("[0-9]{2}").matches(d.supportCode), "código de sustento: 2 dígitos")
        check(Regex("[0-9]{2,3}").matches(d.documentType), "tipo de comprobante: 2 o 3 dígitos")
        check(Regex("[0-9]{3,49}").matches(d.authorization), "autorización: 3 a 49 dígitos")
        val amounts = listOf(d.baseNotSubject, d.baseZero, d.baseTaxed, d.baseExempt, d.ice, d.vatWithheld10, d.vatWithheld20, d.vatWithheld30,
            d.vatWithheld50, d.vatWithheld70, d.vatWithheld100) + d.air.flatMap { listOf(it.base, it.percentage, it.amount) }
        check(amounts.all { it.signum() >= 0 && it.stripTrailingZeros().scale() <= 2 }, "los valores no pueden ser negativos ni llevar más de 2 decimales")
        check((d.baseNotSubject + d.baseZero + d.baseTaxed + d.baseExempt).compareTo(bill.subtotal) == 0, "las bases deben sumar ${bill.subtotal.toPlainString()}")
        check(listOf(d.vatWithheld10, d.vatWithheld20, d.vatWithheld30, d.vatWithheld50, d.vatWithheld70, d.vatWithheld100).sumOf { it } <= bill.tax,
            "la retención de IVA supera el IVA de la factura")
        check(d.paymentMethods.size <= 10 && d.paymentMethods.all { Regex("[0-9]{2}").matches(it) }, "forma de pago: 2 dígitos")
        check(d.air.size <= 20 && d.air.all { Regex("[0-9A-Za-z]{3,5}").matches(it.code) }, "concepto de retención: 3 a 5 caracteres")
        d.retention?.let {
            check(Regex("[0-9]{3}").matches(it.establishment) && Regex("[0-9]{3}").matches(it.emissionPoint) && Regex("[1-9][0-9]{0,8}").matches(it.sequential)
                && Regex("[0-9]{3,49}").matches(it.authorization), "datos del comprobante de retención inválidos")
        }
        data.save(a.tenantId, billId, d)
    }

    suspend fun generate(year: Int, month: Int, req: AtsRequest): AtsFile {
        val a = access.require(ErpPermission.GL_READ)
        if (year !in 2000..2100 || month !in 1..12) throw GlValidationException("período inválido")
        if (req.emission !in setOf("E", "F")) throw GlValidationException("tipo de emisión: E o F")
        if (req.establishments.isEmpty() || !req.establishments.all { Regex("[0-9]{3}").matches(it) && it != "000" })
            throw GlValidationException("indique los establecimientos (3 dígitos)")
        val entity = org.entities(a.tenantId).firstOrNull { it.taxId == req.ruc && it.active } ?: throw GlValidationException("el RUC no es una empresa de la organización")
        val ym = YearMonth.of(year, month); val from = ym.atDay(1); val to = ym.atEndOfMonth()
        val warnings = mutableListOf<String>()

        val bills = purchasing.billsBetween(from, to).sortedBy { it.billDate }
        val extra = data.find(a.tenantId, bills.map { it.id })
        val incomplete = bills.filter { it.id !in extra || !Regex("^[0-9]{3}-[0-9]{3}-[0-9]{9}$").matches(it.number) }
        if (incomplete.isNotEmpty())
            throw GlValidationException("faltan datos del ATS en ${incomplete.size} compra(s): ${incomplete.take(20).joinToString { it.number }}")
        val suppliers = purchasing.suppliers().associateBy { it.id }
        val invoices = receivables.invoicesBetween(from, to)
        val customers = receivables.customers().associateBy { it.id }
        val tax = adjustments.between(from, to)
        if (tax.any { it.kind == AdjustmentKind.CREDIT_NOTE && it.apBillId != null }) warnings += "Hay notas de crédito de proveedores que no se incluyen: agréguelas en el DIMM."
        if (tax.any { it.kind == AdjustmentKind.CREDIT_NOTE && it.arInvoiceId != null }) warnings += "Hay notas de crédito emitidas que no se incluyen: agréguelas en el DIMM."
        warnings += "No incluye comprobantes anulados, exportaciones ni pagos al exterior."

        // Retenciones que nos practicaron, por cliente (según las facturas del período).
        val withheld = tax.filter { it.kind == AdjustmentKind.WITHHOLDING && it.arInvoiceId != null }
        val invoiceCustomer = invoices.associate { it.id to it.customerId }
        if (withheld.any { it.arInvoiceId !in invoiceCustomer }) warnings += "Hay retenciones recibidas sobre facturas de otros meses que no se incluyen."

        data class Sale(val idType: String, val id: String, val count: Int, val zero: BigDecimal, val taxed: BigDecimal, val vat: BigDecimal,
            val retVat: BigDecimal, val retIncome: BigDecimal, val name: String, val byEstablishment: Map<String, BigDecimal>)
        val sales = invoices.groupBy { it.customerId }.map { (cid, list) ->
            val c = customers[cid] ?: throw GlValidationException("factura sin cliente")
            val zero = list.associate { i ->
                val z = req.zeroRatedSales[i.number] ?: if (i.tax.signum() == 0) i.subtotal else BigDecimal.ZERO
                if (z.signum() < 0 || z > i.subtotal) throw GlValidationException("base 0 % inválida en ${i.number}")
                val taxed = i.subtotal - z
                if (taxed.signum() > 0 && RATES.none { r -> (taxed * r - i.tax).abs() <= BigDecimal("0.02") })
                    warnings += "Revise la base de la factura ${i.number}: su IVA no corresponde a una sola tarifa."
                i.number to z
            }
            val mine = withheld.filter { invoiceCustomer[it.arInvoiceId] == cid }
            Sale(c.idType, c.identification, list.size, zero.values.sumOf { it }, list.sumOf { it.subtotal - zero.getValue(it.number) }, list.sumOf { it.tax },
                mine.sumOf { it.vat }, mine.sumOf { it.amount }, c.name, list.groupBy { it.number.take(3) }.mapValues { (_, v) -> v.sumOf { it.subtotal } })
        }.sortedBy { it.id }

        // La ficha técnica indica que las ventas electrónicas no suman al talón resumen.
        val physical = req.emission == "F"
        if (physical && sales.flatMap { it.byEstablishment.keys }.any { it !in req.establishments })
            throw GlValidationException("hay facturas de un establecimiento que no está en la lista")
        val total = if (physical) sales.sumOf { it.zero + it.taxed } else BigDecimal.ZERO

        val x = Xml()
        x.node("iva") {
            leaf("TipoIDInformante", "R"); leaf("IdInformante", req.ruc); leaf("razonSocial", ascii(entity.legalName).take(500))
            leaf("Anio", year.toString()); leaf("Mes", "%02d".format(month))
            leaf("numEstabRuc", "%03d".format(req.establishments.size)); money("totalVentas", total); leaf("codigoOperativo", "IVA")
            if (bills.isNotEmpty()) node("compras") {
                bills.forEach { b -> purchase(b, extra.getValue(b.id), suppliers.getValue(b.supplierId).ruc) }
            }
            if (sales.isNotEmpty()) node("ventas") {
                sales.forEach { s ->
                    node("detalleVentas") {
                        leaf("tpIdCliente", s.idType); leaf("idCliente", s.id)
                        if (s.idType != "07") leaf("parteRelVtas", if (s.id in req.relatedCustomers) "SI" else "NO")
                        if (s.idType == "06") { leaf("tipoCliente", "01"); leaf("denoCli", ascii(s.name).take(500)) }
                        leaf("tipoComprobante", SALES_INVOICE); leaf("tipoEmision", req.emission); leaf("numeroComprobantes", s.count.toString())
                        money("baseNoGraIva", BigDecimal.ZERO); money("baseImponible", s.zero); money("baseImpGrav", s.taxed); money("montoIva", s.vat)
                        money("montoIce", BigDecimal.ZERO); money("valorRetIva", s.retVat); money("valorRetRenta", s.retIncome)
                    }
                }
            }
            node("ventasEstablecimiento") {
                req.establishments.sorted().forEach { code ->
                    node("ventaEst") {
                        leaf("codEstab", code)
                        money("ventasEstab", if (physical) sales.sumOf { it.byEstablishment[code] ?: BigDecimal.ZERO } else BigDecimal.ZERO)
                    }
                }
            }
        }
        val content = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>\n" + x.text
        try {
            schema.newValidator().validate(StreamSource(StringReader(content)))
        } catch (e: org.xml.sax.SAXException) {
            throw GlValidationException("el XML no cumple el esquema del SRI: ${e.message?.take(300)}")
        }
        audit.record(HrAuditEvent(UUID.randomUUID(), a.tenantId, a.userId, "TAX_ATS_GENERATED", "TAX_ATS", UUID.randomUUID(), null,
            mapOf("period" to ym.toString(), "purchases" to bills.size, "saleLines" to sales.size), Instant.now()))
        return AtsFile("AT%02d%d.xml".format(month, year), content, bills.size, sales.size, warnings.distinct())
    }

    private fun Xml.purchase(b: SupplierBill, d: PurchaseAtsData, ruc: String) = node("detalleCompras") {
        val (est, point, seq) = b.number.split("-")
        leaf("codSustento", d.supportCode); leaf("tpIdProv", "01"); leaf("idProv", ruc); leaf("tipoComprobante", d.documentType)
        leaf("parteRel", if (d.relatedParty) "SI" else "NO"); leaf("fechaRegistro", b.billDate.format(date))
        leaf("establecimiento", est); leaf("puntoEmision", point); leaf("secuencial", seq.toLong().toString())
        leaf("fechaEmision", b.billDate.format(date)); leaf("autorizacion", d.authorization)
        money("baseNoGraIva", d.baseNotSubject); money("baseImponible", d.baseZero); money("baseImpGrav", d.baseTaxed); money("baseImpExe", d.baseExempt)
        money("montoIce", d.ice); money("montoIva", b.tax)
        money("valRetBien10", d.vatWithheld10); money("valRetServ20", d.vatWithheld20); money("valorRetBienes", d.vatWithheld30)
        money("valRetServ50", d.vatWithheld50); money("valorRetServicios", d.vatWithheld70); money("valRetServ100", d.vatWithheld100)
        money("totbasesImpReemb", BigDecimal.ZERO)
        node("pagoExterior") { leaf("pagoLocExt", "01"); leaf("aplicConvDobTrib", "NA"); leaf("pagExtSujRetNorLeg", "NA") }
        if (d.paymentMethods.isNotEmpty()) node("formasDePago") { d.paymentMethods.forEach { leaf("formaPago", it) } }
        if (d.air.isNotEmpty()) node("air") {
            d.air.forEach { r -> node("detalleAir") { leaf("codRetAir", r.code); money("baseImpAir", r.base); money("porcentajeAir", r.percentage); money("valRetAir", r.amount) } }
        }
        d.retention?.let {
            leaf("estabRetencion1", it.establishment); leaf("ptoEmiRetencion1", it.emissionPoint); leaf("secRetencion1", it.sequential)
            leaf("autRetencion1", it.authorization); leaf("fechaEmiRet1", it.date.format(date))
        }
    }

    /** Escritor mínimo: solo etiquetas fijas del esquema y valores escapados. */
    private class Xml {
        private val out = StringBuilder()
        val text: String get() = out.toString()
        fun node(name: String, body: Xml.() -> Unit) { out.append('<').append(name).append(">\n"); body(); out.append("</").append(name).append(">\n") }
        fun leaf(name: String, value: String) {
            val safe = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            out.append('<').append(name).append('>').append(safe).append("</").append(name).append(">\n")
        }
        fun money(name: String, v: BigDecimal) = leaf(name, v.setScale(2, RoundingMode.HALF_UP).toPlainString())
    }

    private fun ascii(v: String): String = Normalizer.normalize(v, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        .replace(Regex("[^A-Za-z0-9 ]"), " ").replace(Regex(" +"), " ").trim()

    private companion object {
        /** Código de la factura en el detalle de ventas (ejemplo oficial del ATS). */
        const val SALES_INVOICE = "18"
        val RATES = listOf("0.05", "0.08", "0.12", "0.13", "0.14", "0.15").map(::BigDecimal)
    }
}
