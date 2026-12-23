package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.org.LegalEntity
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.intake.IntakeStatus
import org.stuvvion.stuverp.core.service.intake.SalesIntakeService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import org.stuvvion.stuverp.org.InMemoryOrg
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class SalesIntakeTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val access = erpAccess(principal, InMemoryErpGrants(), audit)
    private val gl = GlService(access, InMemoryGl(), audit, DirectUnitOfWork, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
    private val ar = ReceivablesService(access, InMemoryReceivables(), gl, audit, DirectUnitOfWork)
    private val orgRepo = InMemoryOrg()
    private val intake = SalesIntakeService(access, ar, orgRepo, DirectUnitOfWork)

    private val ruc = "1790012345001"
    private val key = "22122026" + "01" + ruc + "1" + "001001" + "000000123" + "12345678" + "1" + "0"
    private fun factura(buyer: String = "1710034065", type: String = "05") = """<?xml version="1.0" encoding="UTF-8"?>
        <factura id="comprobante" version="1.1.0"><infoTributaria><ambiente>1</ambiente><razonSocial>MI EMPRESA SA</razonSocial><ruc>$ruc</ruc><claveAcceso>$key</claveAcceso><codDoc>01</codDoc>
        <estab>001</estab><ptoEmi>001</ptoEmi><secuencial>000000123</secuencial></infoTributaria>
        <infoFactura><fechaEmision>22/12/2026</fechaEmision><tipoIdentificacionComprador>$type</tipoIdentificacionComprador><razonSocialComprador>JUAN PÉREZ</razonSocialComprador>
        <identificacionComprador>$buyer</identificacionComprador><totalSinImpuestos>100.00</totalSinImpuestos>
        <totalConImpuestos><totalImpuesto><codigo>2</codigo><codigoPorcentaje>4</codigoPorcentaje><baseImponible>100.00</baseImponible><valor>15.00</valor></totalImpuesto></totalConImpuestos>
        <importeTotal>115.00</importeTotal></infoFactura></factura>"""
    private fun autorizada(f: String = factura()) = """<autorizacion><estado>AUTORIZADO</estado><numeroAutorizacion>$key</numeroAutorizacion><comprobante><![CDATA[$f]]></comprobante></autorizacion>"""
    private suspend fun bal(code: String): BigDecimal =
        gl.trialBalance(null, LocalDate.of(2026, 12, 31)).rows.firstOrNull { it.code == code }?.let { it.debit - it.credit } ?: BigDecimal.ZERO

    @Test fun `importa la factura emitida, crea el cliente, contabiliza y es idempotente por clave de acceso`() = runBlocking {
        gl.seedChart()
        val p = intake.preview(autorizada()); assertTrue(p.importable); assertFalse(p.customerExists); assertNull(p.issuerMatchesEntity); assertTrue(ar.customers().isEmpty())
        val r = intake.importInvoice(autorizada())
        assertEquals(IntakeStatus.IMPORTED, r.status); assertEquals("JUAN PÉREZ", r.customer.name); assertEquals("EINVOICE", r.invoice.source); assertEquals(key, r.invoice.sourceRef)
        assertEquals(0, bd("115.00").compareTo(bal("1.1.2.01"))); assertEquals(0, bd("-100.00").compareTo(bal("4.1"))); assertEquals(0, bd("-15.00").compareTo(bal("2.1.2.01")))
        val again = intake.importInvoice(autorizada()); assertEquals(IntakeStatus.ALREADY_IMPORTED, again.status); assertEquals(r.invoice.id, again.invoice.id)
        assertEquals(1, ar.invoices().size); assertEquals(0, bd("115.00").compareTo(bal("1.1.2.01")))
        assertTrue(intake.preview(autorizada()).alreadyImported)
        Unit
    }

    @Test fun `rechaza no autorizados, emisor ajeno y tipos de comprador no soportados`() = runBlocking {
        gl.seedChart()
        assertThrows(GlValidationException::class.java) { runBlocking { intake.importInvoice(factura()) } }                                      // sin autorización
        orgRepo.insertEntity(LegalEntity(UUID.randomUUID(), tenant, "OTRA", "Otra SA", "0990012345001", "EC", "USD", null, true))
        assertEquals(false, intake.preview(autorizada()).issuerMatchesEntity)
        assertThrows(GlValidationException::class.java) { runBlocking { intake.importInvoice(autorizada()) } }                                    // RUC emisor no es de la organización
        orgRepo.insertEntity(LegalEntity(UUID.randomUUID(), tenant, "MIA", "Mi Empresa SA", ruc, "EC", "USD", null, true))
        assertEquals(true, intake.preview(autorizada()).issuerMatchesEntity)
        assertThrows(GlValidationException::class.java) { runBlocking { intake.importInvoice(autorizada(factura("X123", "08"))) } }                // exterior: manual
        assertEquals(IntakeStatus.IMPORTED, intake.importInvoice(autorizada()).status)
        Unit
    }
}
