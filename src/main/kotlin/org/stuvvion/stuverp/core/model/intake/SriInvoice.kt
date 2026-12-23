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

object SriInvoiceParser {
    private const val MAX_BYTES = 2_000_000
    private val DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu")

    fun parse(xml: String): SriInvoice {
        if (xml.isBlank() || xml.length > MAX_BYTES) throw GlValidationException("XML vacío o demasiado grande")
        var root = read(xml).documentElement
        var authorized = false; var authNumber: String? = null
        if (root.tagName == "autorizacion") {
            authorized = text(root, "estado").equals("AUTORIZADO", true); authNumber = text(root, "numeroAutorizacion")
            val inner = text(root, "comprobante") ?: throw GlValidationException("la autorización no incluye el comprobante")
            root = read(inner).documentElement
        }
        if (root.tagName != "factura") throw GlValidationException("solo se importan facturas (el XML es de tipo '${root.tagName}')")
        val trib = child(root, "infoTributaria") ?: throw GlValidationException("falta infoTributaria")
        val info = child(root, "infoFactura") ?: throw GlValidationException("falta infoFactura")
        val ruc = req(trib, "ruc"); if (!ruc.matches(Regex("\\d{13}"))) throw GlValidationException("RUC del emisor inválido")
        val key = req(trib, "claveAcceso"); if (!key.matches(Regex("\\d{49}"))) throw GlValidationException("clave de acceso inválida")
        val number = "${req(trib, "estab")}-${req(trib, "ptoEmi")}-${req(trib, "secuencial")}"
        if (!number.matches(Regex("\\d{3}-\\d{3}-\\d{9}"))) throw GlValidationException("número de comprobante inválido")
        val date = runCatching { LocalDate.parse(req(info, "fechaEmision"), DATE) }.getOrElse { throw GlValidationException("fecha de emisión inválida") }
        val subtotal = money(req(info, "totalSinImpuestos")); val total = money(req(info, "importeTotal"))
        val vat = (child(info, "totalConImpuestos")?.let { children(it, "totalImpuesto") } ?: emptyList())
            .filter { text(it, "codigo") == "2" }.fold(BigDecimal.ZERO) { s, t -> s + money(req(t, "valor")) }
        val warnings = mutableListOf<String>()
        if (!authorized) warnings += "El XML no trae la autorización del SRI: no se puede importar hasta tener el comprobante autorizado."
        val other = total - subtotal - vat
        if (other.signum() != 0) warnings += "El total difiere del subtotal más IVA en ${other.toPlainString()} (otros impuestos, propinas o descuentos): revisar antes de contabilizar."
        if (!key.startsWith(date.format(DateTimeFormatter.ofPattern("ddMMuuuu"))) || key.substring(10, 23) != ruc) warnings += "La clave de acceso no coincide con la fecha o el RUC del emisor."
        return SriInvoice(ruc, req(trib, "razonSocial"), number, key, date, text(info, "identificacionComprador"), subtotal, vat, total, authorized, authNumber, warnings,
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
