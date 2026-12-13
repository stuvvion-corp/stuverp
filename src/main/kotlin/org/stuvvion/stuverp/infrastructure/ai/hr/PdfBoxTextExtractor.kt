package org.stuvvion.stuverp.infrastructure.ai.hr

import org.apache.pdfbox.Loader
import org.apache.pdfbox.text.PDFTextStripper
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.port.output.hr.DocumentTextExtractorPort

/** Extrae la capa de texto de PDF (sin OCR). Limita páginas y caracteres para acotar costo y memoria. */
@Component
class PdfBoxTextExtractor : DocumentTextExtractorPort {

    override fun extract(contentType: String, bytes: ByteArray, maxChars: Int): String {
        if (!contentType.equals("application/pdf", ignoreCase = true)) throw HrConflictException("Solo se procesan CV en PDF")
        val text = try {
            Loader.loadPDF(bytes).use { doc ->
                if (doc.isEncrypted) throw HrConflictException("El PDF está protegido")
                PDFTextStripper().apply { startPage = 1; endPage = minOf(doc.numberOfPages, MAX_PAGES) }.getText(doc)
            }
        } catch (e: HrConflictException) {
            throw e
        } catch (e: Exception) {
            throw HrConflictException("El PDF no se pudo leer")
        }
        return text.replace(Regex("[\\t\\x0B\\f\\r ]+"), " ").replace(Regex("\\n{3,}"), "\n\n").trim().take(maxChars)
    }

    private companion object { const val MAX_PAGES = 15 }
}
