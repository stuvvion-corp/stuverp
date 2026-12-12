package org.stuvvion.stuverp.infrastructure.document.hr

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.port.output.hr.PdfRendererPort
import java.io.ByteArrayOutputStream
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.xml.sax.InputSource

/**
 * XHTML → PDF con openhtmltopdf (PDFBox 3). Ningún recurso externo se resuelve (imágenes/CSS remotos o de archivo quedan
 * sin cargar; solo se admiten `data:`), lo que evita SSRF y lectura de archivos locales desde plantillas. El XHTML se analiza
 * antes con un parser estricto sin DOCTYPE ni entidades externas (XXE).
 */
@Component
class OpenHtmlPdfRenderer : PdfRendererPort {
    override fun render(xhtml: String): ByteArray {
        val dom = parse(xhtml)
        return try { draw(dom) } catch (e: Exception) {
            throw HrValidationException("No se pudo generar el PDF: ${e.javaClass.simpleName}")
        }
    }

    private fun draw(dom: Document): ByteArray =
        ByteArrayOutputStream().use { out ->
            PdfRendererBuilder()
                .useFastMode()
                .useUriResolver { _, uri -> uri.takeIf { it.startsWith("data:") } }
                .withW3cDocument(dom, null)
                .toStream(out)
                .run()
            out.toByteArray()
        }

    private fun parse(xhtml: String): Document = try {
        val f = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            isXIncludeAware = false
            isExpandEntityReferences = false
            isNamespaceAware = true
        }
        f.newDocumentBuilder().apply { setErrorHandler(null) }.parse(InputSource(StringReader(xhtml)))
    } catch (e: Exception) {
        // El detalle del parser puede incluir fragmentos de la plantilla: se resume.
        throw HrValidationException("La plantilla no es XHTML bien formado")
    }
}
