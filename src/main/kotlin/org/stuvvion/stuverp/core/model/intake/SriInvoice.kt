package org.stuvvion.stuverp.core.model.intake

import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/** Factura electrónica del SRI recibida de un proveedor (XML `factura`, opcionalmente envuelta en `autorizacion`). */
data class SriInvoice(
    val supplierRuc: String, val supplierName: String, val number: String, val accessKey: String, val issueDate: LocalDate,
    val buyerId: String?, val subtotal: BigDecimal, val vat: BigDecimal, val total: BigDecimal,
    /** Solo true si el XML trae el sobre `autorizacion` con estado AUTORIZADO. */
    val authorized: Boolean, val authorizationNumber: String?,
    val warnings: List<String>,
    /** Código SRI del comprador (04 RUC, 05 cédula, 06 pasaporte, 07 consumidor final, 08 exterior) y su razón social. */
    val buyerIdType: String? = null, val buyerName: String? = null,
)

/** Nota de crédito electrónica sobre la factura `invoiceNumber`. */
data class SriCreditNote(val issuerRuc: String, val issuerName: String, val number: String, val accessKey: String, val issueDate: LocalDate, val buyerId: String,
    val invoiceNumber: String, val subtotal: BigDecimal, val vat: BigDecimal, val total: BigDecimal, val authorized: Boolean)

/** Valores retenidos por factura: `income` = renta, `vat` = IVA. */
data class SriWithheldInvoice(val invoiceNumber: String, val income: BigDecimal, val vat: BigDecimal)
/** Comprobante de retención: el emisor retiene (es quien compró); el sujeto retenido es quien vendió. */
data class SriWithholding(val issuerRuc: String, val issuerName: String, val number: String, val accessKey: String, val issueDate: LocalDate, val subjectId: String,
    val invoices: List<SriWithheldInvoice>, val authorized: Boolean)

object SriInvoiceParser {
    private const val MAX_BYTES = 2_000_000
    private val DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu")
    private val NUMBER = Regex("\\d{3}-\\d{3}-\\d{9}")

    /** Comprobante ya desenvuelto. `root` conserva el nombre de etiqueta del SRI (factura, notaCredito, comprobanteRetencion…). */
    private class Envelope(val root: Element, val authorized: Boolean, val authNumber: String?)
    private data class Header(val ruc: String, val name: String, val key: String, val number: String)

    private fun open(xml: String): Envelope {
        if (xml.isBlank() || xml.length > MAX_BYTES) throw GlValidationException("XML vacío o demasiado grande")
        val root = read(xml).documentElement
        if (root.tagName != "autorizacion") return Envelope(root, false, null)
        val inner = text(root, "comprobante") ?: throw GlValidationException("la autorización no incluye el comprobante")
        return Envelope(read(inner).documentElement, text(root, "estado").equals("AUTORIZADO", true), text(root, "numeroAutorizacion"))
    }

    private fun header(root: Element): Header {
        val trib = child(root, "infoTributaria") ?: throw GlValidationException("falta infoTributaria")
        val ruc = req(trib, "ruc"); if (!ruc.matches(Regex("\\d{13}"))) throw GlValidationException("RUC del emisor inválido")
        val key = req(trib, "claveAcceso"); if (!key.matches(Regex("\\d{49}"))) throw GlValidationException("clave de acceso inválida")
        val number = "${req(trib, "estab")}-${req(trib, "ptoEmi")}-${req(trib, "secuencial")}"
        if (!number.matches(NUMBER)) throw GlValidationException("número de comprobante inválido")
        return Header(ruc, req(trib, "razonSocial"), key, number)
    }

    private fun vat(info: Element) = (child(info, "totalConImpuestos")?.let { children(it, "totalImpuesto") } ?: emptyList())
        .filter { text(it, "codigo") == "2" }.fold(BigDecimal.ZERO) { s, t -> s + money(req(t, "valor")) }
    private fun date(e: Element, name: String) = runCatching { LocalDate.parse(req(e, name), DATE) }.getOrElse { throw GlValidationException("fecha inválida en $name") }

    /** Nombre de la etiqueta raíz del comprobante: factura, notaCredito, comprobanteRetencion… */
    fun kindOf(xml: String): String = open(xml).root.tagName

    /** `notaCredito` (XSD 1.0.0 y 1.1.0): modifica una factura (codDocModificado 01). */
    fun parseCreditNote(xml: String): SriCreditNote {
        val env = open(xml); val root = env.root
        if (root.tagName != "notaCredito") throw GlValidationException("el XML no es una nota de crédito")
        val h = header(root); val info = child(root, "infoNotaCredito") ?: throw GlValidationException("falta infoNotaCredito")
        if (req(info, "codDocModificado") != "01") throw GlValidationException("la nota de crédito no modifica una factura")
        val target = req(info, "numDocModificado"); if (!target.matches(NUMBER)) throw GlValidationException("número del documento modificado inválido")
        return SriCreditNote(h.ruc, h.name, h.number, h.key, date(info, "fechaEmision"), req(info, "identificacionComprador"), target,
            money(req(info, "totalSinImpuestos")), vat(info), money(req(info, "valorModificacion")), env.authorized)
    }

    /** `comprobanteRetencion`: 2.0.0 (docsSustento/docSustento/retenciones/retencion) y 1.0.0 (impuestos/impuesto). Códigos: 1 renta, 2 IVA, 6 ISD. */
    fun parseWithholding(xml: String): SriWithholding {
        val env = open(xml); val root = env.root
        if (root.tagName != "comprobanteRetencion") throw GlValidationException("el XML no es un comprobante de retención")
        val h = header(root); val info = child(root, "infoCompRetencion") ?: throw GlValidationException("falta infoCompRetencion")
        val rows: List<Triple<String, String, BigDecimal>> = child(root, "docsSustento")?.let { ds ->
            children(ds, "docSustento").flatMap { d -> (child(d, "retenciones")?.let { children(it, "retencion") } ?: emptyList()).map { r -> supportNumber(d) to r } }
        }?.map { (n, r) -> Triple(n, req(r, "codigo"), money(req(r, "valorRetenido"))) }
            ?: (child(root, "impuestos")?.let { children(it, "impuesto") } ?: emptyList()).map { Triple(supportNumber(it), req(it, "codigo"), money(req(it, "valorRetenido"))) }
        if (rows.isEmpty()) throw GlValidationException("la retención no trae valores")
        rows.firstOrNull { it.second !in setOf("1", "2") }?.let { throw GlValidationException("impuesto de retención no soportado (código ${it.second}); regístrela manualmente") }
        val lines = rows.groupBy { it.first }.map { (n, l) ->
            fun sum(code: String) = l.filter { it.second == code }.fold(BigDecimal.ZERO) { s, r -> s + r.third }
            SriWithheldInvoice(n, sum("1"), sum("2"))
        }
        return SriWithholding(h.ruc, h.name, h.number, h.key, date(info, "fechaEmision"), req(info, "identificacionSujetoRetenido"), lines, env.authorized)
    }

    private fun supportNumber(e: Element): String {
        if (req(e, "codDocSustento") != "01") throw GlValidationException("solo se importan retenciones sobre facturas (documento ${req(e, "codDocSustento")})")
        val n = text(e, "numDocSustento")?.takeIf { it.matches(Regex("\\d{15}")) } ?: throw GlValidationException("número del documento de sustento inválido")
        return "${n.substring(0, 3)}-${n.substring(3, 6)}-${n.substring(6)}"
    }

    fun parse(xml: String): SriInvoice {
        val env = open(xml); val root = env.root; val authorized = env.authorized
        if (root.tagName != "factura") throw GlValidationException("solo se importan facturas (el XML es de tipo '${root.tagName}')")
        val (ruc, name, key, number) = header(root)
        val info = child(root, "infoFactura") ?: throw GlValidationException("falta infoFactura")
        val date = date(info, "fechaEmision")
        val subtotal = money(req(info, "totalSinImpuestos")); val total = money(req(info, "importeTotal"))
        val vat = vat(info)
        val warnings = mutableListOf<String>()
        if (!authorized) warnings += "El XML no trae la autorización del SRI: no se puede importar hasta tener el comprobante autorizado."
        val other = total - subtotal - vat
        if (other.signum() != 0) warnings += "El total difiere del subtotal más IVA en ${other.toPlainString()} (otros impuestos, propinas o descuentos): revisar antes de contabilizar."
        if (!key.startsWith(date.format(DateTimeFormatter.ofPattern("ddMMuuuu"))) || key.substring(10, 23) != ruc) warnings += "La clave de acceso no coincide con la fecha o el RUC del emisor."
        return SriInvoice(ruc, name, number, key, date, text(info, "identificacionComprador"), subtotal, vat, total, authorized, env.authNumber, warnings,
            text(info, "tipoIdentificacionComprador"), text(info, "razonSocialComprador"))
    }

    private fun read(xml: String): org.w3c.dom.Document = try {
        DocumentBuilderFactory.newInstance().apply {
            // XML externo no confiable: sin DTD ni entidades externas (XXE).
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            isXIncludeAware = false; isExpandEntityReferences = false
        }.newDocumentBuilder().parse(InputSource(StringReader(xml.trim()))).also { it.documentElement.normalize() }
    } catch (e: org.xml.sax.SAXException) { throw GlValidationException("XML mal formado") }
    private fun money(s: String): BigDecimal = runCatching { BigDecimal(s.trim()) }.getOrElse { throw GlValidationException("importe inválido: '$s'") }
    private fun children(e: Element, name: String) = (0 until e.childNodes.length).map { e.childNodes.item(it) }.filter { it.nodeType == Node.ELEMENT_NODE && it.nodeName == name }.map { it as Element }
    private fun child(e: Element, name: String) = children(e, name).firstOrNull()
    private fun text(e: Element, name: String) = child(e, name)?.textContent?.trim()?.takeIf { it.isNotEmpty() }
    private fun req(e: Element, name: String) = text(e, name) ?: throw GlValidationException("falta el campo $name")
}
