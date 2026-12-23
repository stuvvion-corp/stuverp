package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import org.stuvvion.stuverp.core.service.tax.TaxReportService
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class TaxReportTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val access = erpAccess(principal, InMemoryErpGrants(), audit)
    private val gl = GlService(access, InMemoryGl(), audit, DirectUnitOfWork, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
    private val inv = InventoryService(access, InMemoryInventory(), audit, DirectUnitOfWork, gl)
    private val pur = PurchasingService(access, InMemoryPurchasing(), inv, gl, audit, DirectUnitOfWork, org.stuvvion.stuverp.core.port.output.approval.ApprovalGate.None)
    private val ar = ReceivablesService(access, InMemoryReceivables(), gl, audit, DirectUnitOfWork)
    private val tax = TaxReportService(gl, ar, pur)

    @Test fun `resumen de IVA y borrador de ATS salen de los documentos reales del periodo`() = runBlocking {
        gl.seedChart()
        val c = ar.createCustomer("05", validCedula("171003406"), "Ana", null); val s = pur.createSupplier("1790012345001", "Proveedor SA", null, 0)
        // noviembre: compra con IVA 30 -> crédito tributario que se arrastra
        pur.registerBill(s.id, null, "001-001-000000010", LocalDate.of(2026, 11, 5), bd("200"), bd("30"), "5.2.6")
        // diciembre: ventas 1000 + IVA 150; compras 300 + IVA 45
        ar.registerInvoice(c.id, "001-001-000000001", LocalDate.of(2026, 12, 3), bd("600"), bd("90"))
        ar.registerInvoice(c.id, "001-001-000000002", LocalDate.of(2026, 12, 9), bd("400"), bd("60"))
        pur.registerBill(s.id, null, "001-001-000000123", LocalDate.of(2026, 12, 10), bd("300"), bd("45"), "5.2.6")
        val v = tax.vatSummary(2026, 12)
        assertTrue(v.balanced); assertEquals(0, bd("1000").compareTo(v.salesBase)); assertEquals(0, bd("150").compareTo(v.vatCollected))
        assertEquals(0, bd("45").compareTo(v.vatOnPurchases)); assertEquals(0, bd("30").compareTo(v.previousTaxCredit))
        assertEquals(0, bd("75").compareTo(v.vatPayable)); assertEquals(0, BigDecimal.ZERO.compareTo(v.taxCreditForNextMonth))   // 150 - 45 - 30
        val nov = tax.vatSummary(2026, 11); assertEquals(0, bd("30").compareTo(nov.taxCreditForNextMonth)); assertEquals(0, BigDecimal.ZERO.compareTo(nov.vatPayable))
        val a = tax.atsDraft(2026, 12)
        assertEquals(1, a.sales.size); assertEquals(2, a.sales[0].documents); assertEquals(0, bd("1000").compareTo(a.sales[0].taxableBase)); assertEquals(0, bd("150").compareTo(a.sales[0].vat))
        assertEquals(1, a.purchases.size); assertEquals("001", a.purchases[0].establishment); assertEquals("000000123", a.purchases[0].sequential)
        assertThrows(GlValidationException::class.java) { runBlocking { tax.vatSummary(2026, 13) } }
        Unit
    }
}
