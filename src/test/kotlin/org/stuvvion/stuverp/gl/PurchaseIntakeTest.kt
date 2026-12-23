package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.intake.IntakeStatus
import org.stuvvion.stuverp.core.service.intake.PurchaseIntakeService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class PurchaseIntakeTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID(); private val ana = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val grants = InMemoryErpGrants(); private val access = erpAccess(principal, grants, audit)
    private val gl = GlService(access, InMemoryGl(), audit, DirectUnitOfWork, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
    private val pur = PurchasingService(access, InMemoryPurchasing(), InventoryService(access, InMemoryInventory(), audit, DirectUnitOfWork, gl), gl, audit, DirectUnitOfWork, org.stuvvion.stuverp.core.port.output.approval.ApprovalGate.None)
    private val intake = PurchaseIntakeService(access, pur, DirectUnitOfWork)

    private val ruc = "1790012345001"
    private val key = "22122026" + "01" + ruc + "1" + "001001" + "000000123" + "12345678" + "1" + "0"
    private fun factura(seq: String = "000000123", total: String = "115.00", extra: String = "") = """<?xml version="1.0" encoding="UTF-8"?>
        <factura id="comprobante" version="1.1.0"><infoTributaria><ambiente>1</ambiente><razonSocial>PROVEEDOR &amp; CIA SA</razonSocial><ruc>$ruc</ruc><claveAcceso>$key</claveAcceso><codDoc>01</codDoc>
        <estab>001</estab><ptoEmi>001</ptoEmi><secuencial>$seq</secuencial></infoTributaria>
        <infoFactura><fechaEmision>22/12/2026</fechaEmision><identificacionComprador>0999999999001</identificacionComprador><totalSinImpuestos>100.00</totalSinImpuestos>
        <totalConImpuestos><totalImpuesto><codigo>2</codigo><codigoPorcentaje>4</codigoPorcentaje><baseImponible>100.00</baseImponible><valor>15.00</valor></totalImpuesto>$extra</totalConImpuestos>
        <importeTotal>$total</importeTotal></infoFactura></factura>"""
    private fun autorizada(f: String = factura(), estado: String = "AUTORIZADO") =
        """<autorizacion><estado>$estado</estado><numeroAutorizacion>$key</numeroAutorizacion><comprobante><![CDATA[$f]]></comprobante></autorizacion>"""
    private suspend fun bal(code: String): BigDecimal =
        gl.trialBalance(null, LocalDate.of(2026, 12, 31)).rows.firstOrNull { it.code == code }?.let { it.debit - it.credit } ?: BigDecimal.ZERO

    @Test fun `preview lee el XML sin escribir y detecta proveedor nuevo`() = runBlocking {
        gl.seedChart()
        val p = intake.preview(autorizada())
        assertEquals("001-001-000000123", p.invoice.number); assertEquals(ruc, p.invoice.supplierRuc); assertEquals(0, bd("15.00").compareTo(p.invoice.vat))
        assertEquals("PROVEEDOR & CIA SA", p.invoice.supplierName); assertEquals(LocalDate.of(2026, 12, 22), p.invoice.issueDate)
        assertTrue(p.importable); assertFalse(p.supplierExists); assertTrue(p.invoice.warnings.isEmpty()); assertTrue(pur.suppliers().isEmpty())
        assertFalse(intake.preview(factura()).importable)                                    // sin sobre de autorización
        Unit
    }

    @Test fun `importar crea proveedor y factura, contabiliza y es idempotente`() = runBlocking {
        gl.seedChart()
        val r = intake.importBill(autorizada(), "5.2.6")
        assertEquals(IntakeStatus.IMPORTED, r.status); assertEquals("PROVEEDOR & CIA SA", r.supplier.name)
        assertEquals(0, bd("115.00").compareTo(r.bill!!.total))
        assertEquals(0, bd("100.00").compareTo(bal("5.2.6"))); assertEquals(0, bd("15.00").compareTo(bal("1.1.3.01"))); assertEquals(0, bd("-115.00").compareTo(bal("2.1.1.01")))
        val again = intake.importBill(autorizada(), "5.2.6")
        assertEquals(IntakeStatus.ALREADY_IMPORTED, again.status); assertEquals(r.bill.id, again.bill!!.id)
        assertEquals(1, pur.bills().size); assertEquals(1, pur.suppliers().size); assertEquals(0, bd("100.00").compareTo(bal("5.2.6")))
        assertTrue(intake.preview(autorizada()).alreadyImported)
        val second = intake.importBill(autorizada(factura("000000124")), "5.2.6")             // mismo proveedor, otra factura
        assertEquals(IntakeStatus.IMPORTED, second.status); assertEquals(1, pur.suppliers().size); assertEquals(2, pur.bills().size)
        Unit
    }

    @Test fun `rechaza no autorizados, otros comprobantes, totales que no cuadran y entidades externas`() = runBlocking {
        gl.seedChart()
        fun bad(xml: String) = assertThrows(GlValidationException::class.java) { runBlocking { intake.importBill(xml, "5.2.6") } }
        bad(factura()); bad(autorizada(estado = "NO AUTORIZADO")); bad(autorizada(factura(total = "120.00")))
        bad(autorizada("<notaCredito/>")); bad("<factura>"); bad("")
        bad("""<?xml version="1.0"?><!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]><factura>&e;</factura>""")
        assertTrue(pur.bills().isEmpty()); assertTrue(pur.suppliers().isEmpty())
        Unit
    }

    @Test fun `quien no tiene permisos de compras no puede leer ni importar`() = runBlocking {
        gl.seedChart(); access.grant(ana, ErpRole.SALES); principal.principal = AuthenticatedPrincipal(ana, tenant, "MEMBER")
        assertThrows(GlForbiddenException::class.java) { runBlocking { intake.preview(autorizada()) } }
        assertThrows(GlForbiddenException::class.java) { runBlocking { intake.importBill(autorizada(), "5.2.6") } }
        principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER"); Unit
    }
}
