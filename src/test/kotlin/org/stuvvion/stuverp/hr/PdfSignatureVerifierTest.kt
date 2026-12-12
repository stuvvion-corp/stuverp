package org.stuvvion.stuverp.hr

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.stuvvion.stuverp.core.model.hr.HrUnavailableException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.infrastructure.document.hr.OpenHtmlPdfRenderer
import org.stuvvion.stuverp.infrastructure.document.hr.PdfBoxSignatureVerifier
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.test.*

class PdfSignatureVerifierTest {
    private val pki = TestPki()
    private val pdf = OpenHtmlPdfRenderer().render("<html><body><p>Contrato</p></body></html>")
    private val verifier = PdfBoxSignatureVerifier(listOf(pki.ca))

    @Test
    fun `verifica firma valida, identidad y doble firma incremental`() {
        val one = TestPki.sign(pdf, pki.issue("Ana Paz", "1710034065"))
        val v = verifier.verify(one)
        val s = v.signatures.single()
        assertTrue(s.integrityValid && s.chainTrusted && s.certificateValidAtSigning && s.coversWholeDocument, s.problems.toString())
        assertTrue(s.identityValues.contains("1710034065"))
        assertNotNull(s.signingTime)
        assertEquals("SHA256", s.digestAlgorithm.uppercase().replace("-", ""))
        val two = TestPki.sign(one, pki.issue("Luis Mora", "0912345675"))
        val v2 = verifier.verify(two)
        assertEquals(2, v2.signatures.size)
        assertFalse(v2.signatures[0].coversWholeDocument)
        assertTrue(v2.signatures.all { it.integrityValid && it.chainTrusted })
    }

    @Test
    fun `detecta alteracion, CA no confiable y certificado vencido`() {
        val signed = TestPki.sign(pdf, pki.issue("Ana Paz", "1710034065"))
        assertFalse(verifier.verify(signed + "\n%extra".toByteArray()).signatures.single().coversWholeDocument)
        // Byte del comentario binario de la cabecera: el PDF sigue siendo legible, pero cambia el contenido firmado.
        val tampered = signed.copyOf().also { b -> b[10] = (b[10] + 1).toByte() }
        val t = runCatching { verifier.verify(tampered).signatures.single() }.getOrNull()
        assertTrue(t == null || !t.integrityValid)
        val other = TestPki("CN=Otra CA, C=EC")
        assertFalse(verifier.verify(TestPki.sign(pdf, other.issue("Ana Paz", "1710034065"))).signatures.single().chainTrusted)
        val expired = pki.issue("Ana Paz", "1710034065", Instant.now().minus(30, ChronoUnit.DAYS), Instant.now().minus(1, ChronoUnit.DAYS))
        assertFalse(verifier.verify(TestPki.sign(pdf, expired)).signatures.single().certificateValidAtSigning)
    }

    @Test
    fun `falla cerrado sin CA y con archivos no PDF`() {
        assertThrows<HrUnavailableException> { PdfBoxSignatureVerifier(emptyList()).verify(pdf) }
        assertThrows<HrValidationException> { verifier.verify("no es pdf".toByteArray()) }
        assertTrue(verifier.verify(pdf).signatures.isEmpty())
    }
}
