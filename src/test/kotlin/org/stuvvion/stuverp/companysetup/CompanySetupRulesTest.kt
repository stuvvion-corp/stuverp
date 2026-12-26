package org.stuvvion.stuverp.companysetup

import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.companysetup.CompanySetupRules
import org.stuvvion.stuverp.core.model.companysetup.TaxRegime
import org.stuvvion.stuverp.core.model.org.OrgRules
import org.stuvvion.stuverp.infrastructure.sri.SriCatastroJson
import tools.jackson.databind.json.JsonMapper
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompanySetupRulesTest {
    private fun taxpayer(json: String) = SriCatastroJson.taxpayer(JsonMapper().readTree(json), "1790012345001", null)!!
    private fun names(json: String) = CompanySetupRules.propose(taxpayer(json)).obligations.map { it.name }

    @Test
    fun `sociedad en regimen general declara mensual, lleva contabilidad y presenta ATS`() {
        val p = CompanySetupRules.propose(taxpayer("""{"razonSocial":"ACME S.A.","tipoContribuyente":"SOCIEDAD","regimen":"GENERAL","estadoContribuyenteRuc":"ACTIVO","agenteRetencion":"SI"}"""))
        assertEquals(TaxRegime.GENERAL, p.regime)
        assertEquals(true, p.accountingRequired)
        val names = p.obligations.map { it.name }
        listOf("IVA (formulario 104)", "Impuesto a la renta (formulario 101)", "Retenciones (formulario 103)", "Anexo transaccional (ATS)", "Contabilidad")
            .forEach { assertTrue(it in names, it) }
        assertTrue(OrgRules.code(p.suggestedCode) == p.suggestedCode)
    }

    @Test
    fun `negocio popular no declara IVA`() {
        val json = """{"razonSocial":"JUAN","tipoContribuyente":"PERSONA NATURAL","regimen":"RIMPE","categoria":"NEGOCIO POPULAR","obligadoLlevarContabilidad":"NO"}"""
        assertEquals(TaxRegime.RIMPE_NEGOCIO_POPULAR, CompanySetupRules.regime(taxpayer(json)))
        assertTrue(names(json).none { it.startsWith("IVA") })
    }

    @Test
    fun `sin categoria o sin regimen no inventa obligaciones y pide confirmar`() {
        val rimpe = CompanySetupRules.propose(taxpayer("""{"razonSocial":"JUAN","regimen":"RIMPE"}"""))
        assertEquals(TaxRegime.RIMPE_SIN_CATEGORIA, rimpe.regime)
        assertNull(rimpe.accountingRequired)
        assertTrue(rimpe.obligations.isEmpty() && rimpe.warnings.isNotEmpty())
        assertEquals(TaxRegime.DESCONOCIDO, CompanySetupRules.regime(taxpayer("""{"razonSocial":"JUAN"}""")))
    }
}
