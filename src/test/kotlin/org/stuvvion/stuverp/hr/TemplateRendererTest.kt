package org.stuvvion.stuverp.hr

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.service.hr.contract.TemplateRenderer
import org.stuvvion.stuverp.infrastructure.document.hr.OpenHtmlPdfRenderer
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TemplateRendererTest {

    @Test
    fun `solo admite variables conocidas y extra, sin marcado peligroso`() {
        TemplateRenderer.validate(SAMPLE_CONTRACT)
        assertThrows<HrValidationException> { TemplateRenderer.validate("<p>{{employee.password}}</p>") }
        assertThrows<HrValidationException> { TemplateRenderer.validate("<p>{{extra.a-b}}</p>") }
        assertThrows<HrValidationException> { TemplateRenderer.validate("<html><body><script>x()</script></body></html>") }
        assertThrows<HrValidationException> { TemplateRenderer.validate("<!DOCTYPE x [<!ENTITY e SYSTEM 'file:///etc/passwd'>]><p>&e;</p>") }
        assertThrows<HrValidationException> { TemplateRenderer.validateExtra(mapOf("bad key" to "x")) }
    }

    @Test
    fun `escapa valores y exige todos los datos`() {
        val out = TemplateRenderer.render("<p>{{ employee.fullName }}</p>", mapOf("employee.fullName" to "Ana <b>&</b>"))
        assertEquals("<p>Ana &lt;b&gt;&amp;&lt;/b&gt;</p>", out)
        assertThrows<HrValidationException> { TemplateRenderer.render("<p>{{employee.email}}</p>", emptyMap()) }
    }

    @Test
    fun `genera PDF y rechaza XHTML mal formado o recursos externos`() {
        val r = OpenHtmlPdfRenderer()
        val pdf = r.render("<html><body><p>Hola</p><img src=\"http://127.0.0.1:1/x.png\"/></body></html>")
        assertTrue(String(pdf, 0, 5) == "%PDF-")
        assertThrows<HrValidationException> { r.render("<html><body><p>sin cerrar</body></html>") }
    }
}
