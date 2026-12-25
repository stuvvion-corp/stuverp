package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.port.output.hr.FieldCipherPort
import org.stuvvion.stuverp.core.port.output.intake.*
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.intake.EinvoicingSyncService
import org.stuvvion.stuverp.core.service.intake.SalesIntakeService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import org.stuvvion.stuverp.org.InMemoryOrg
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class EinvoicingSyncTest {
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID()
    private val access = erpAccess(FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER")), InMemoryErpGrants(), InMemoryAudit())
    private val clock = Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC)
    private val gl = GlService(access, InMemoryGl(), InMemoryAudit(), DirectUnitOfWork, clock)
    private val ar = ReceivablesService(access, InMemoryReceivables(), gl, InMemoryAudit(), DirectUnitOfWork)
    private val ruc = "1790012345001"
    private val key = "22122026" + "01" + ruc + "2" + "001001" + "000000123" + "12345678" + "1" + "0"
    private val xml = """<autorizacion><estado>AUTORIZADO</estado><numeroAutorizacion>$key</numeroAutorizacion><comprobante><![CDATA[<factura id="comprobante" version="1.1.0">
        <infoTributaria><ambiente>2</ambiente><razonSocial>MI EMPRESA SA</razonSocial><ruc>$ruc</ruc><claveAcceso>$key</claveAcceso><codDoc>01</codDoc><estab>001</estab><ptoEmi>001</ptoEmi><secuencial>000000123</secuencial></infoTributaria>
        <infoFactura><fechaEmision>22/12/2026</fechaEmision><tipoIdentificacionComprador>05</tipoIdentificacionComprador><razonSocialComprador>ANA</razonSocialComprador><identificacionComprador>1710034065</identificacionComprador>
        <totalSinImpuestos>100.00</totalSinImpuestos><totalConImpuestos><totalImpuesto><codigo>2</codigo><codigoPorcentaje>4</codigoPorcentaje><baseImponible>100.00</baseImponible><valor>15.00</valor></totalImpuesto></totalConImpuestos>
        <importeTotal>115.00</importeTotal></infoFactura></factura>]]></comprobante></autorizacion>"""

    private val store = object : EinvoicingLinkRepositoryPort {
        var link: EinvoicingLink? = null
        override suspend fun find(tenantId: UUID) = link?.takeIf { it.tenantId == tenantId }
        override suspend fun save(link: EinvoicingLink) { this.link = link }
        override suspend fun delete(tenantId: UUID) { link = null }
    }
    private val remote = object : EinvoicingClientPort {
        var valid = true
        override suspend fun authorizedInvoices(apiKey: String, from: LocalDate, offset: Int, limit: Int): List<IssuedDocument> {
            if (!valid) throw EinvoicingUnavailableException("clave rechazada")
            return if (offset == 0) listOf(IssuedDocument(UUID.randomUUID(), key)) else emptyList()
        }
        override suspend fun authorizedXml(apiKey: String, documentId: UUID) = xml
    }
    private val cipher = object : FieldCipherPort {
        override fun encrypt(plain: String, context: String) = "x:$plain"
        override fun decrypt(cipherText: String, context: String) = cipherText.removePrefix("x:")
    }
    private val sync = EinvoicingSyncService(access, store, remote, cipher, ar, SalesIntakeService(access, ar, InMemoryOrg(), DirectUnitOfWork), clock)

    @Test fun `las facturas autorizadas pasan una sola vez a cartera`() = runBlocking {
        gl.seedChart()
        assertFalse(sync.status().connected)
        assertThrows(GlValidationException::class.java) { runBlocking { sync.connect("otra-cosa", null) } }
        sync.connect("stv_prueba", null)
        assertNotEquals("stv_prueba", store.link!!.encryptedKey)
        assertEquals(1, sync.sync().imported)
        assertEquals(0, sync.sync().imported)
        sync.refreshIfStale()
        assertEquals(1, ar.invoices().size)
        assertEquals(LocalDate.of(2026, 12, 22), sync.status().syncedThrough)
        remote.valid = false
        assertThrows(GlValidationException::class.java) { runBlocking { sync.sync() } }
        assertEquals("clave rechazada", sync.status().lastError)
        sync.disconnect()
        assertFalse(sync.status().connected)
    }
}
