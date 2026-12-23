package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.intake.TaxAdjustment
import org.stuvvion.stuverp.core.model.org.LegalEntity
import org.stuvvion.stuverp.core.port.output.approval.ApprovalGate
import org.stuvvion.stuverp.core.port.output.intake.TaxAdjustmentRepositoryPort
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.intake.IntakeStatus
import org.stuvvion.stuverp.core.service.intake.TaxDocumentService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService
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

class InMemoryTaxAdjustments : TaxAdjustmentRepositoryPort {
    val rows = mutableListOf<TaxAdjustment>()
    override suspend fun insert(a: TaxAdjustment) = if (rows.any { it.tenantId == a.tenantId && it.accessKey == a.accessKey && it.invoiceNumber == a.invoiceNumber }) false else rows.add(a)
    override suspend fun byAccessKey(tenantId: UUID, accessKey: String) = rows.filter { it.tenantId == tenantId && it.accessKey == accessKey }
    override suspend fun between(tenantId: UUID, from: LocalDate, to: LocalDate) = rows.filter { it.tenantId == tenantId && it.date in from..to }
}

/** XML con las etiquetas de los XSD del SRI (NotaCredito 1.1.0 y ComprobanteRetencion 1.0.0 / 2.0.0). */
object SriXml {
    fun key(codDoc: String, ruc: String, seq: String) = "22122026" + codDoc + ruc + "1" + "001001" + seq + "12345678" + "1" + "0"
    private fun trib(codDoc: String, ruc: String, seq: String) = "<infoTributaria><ambiente>1</ambiente><tipoEmision>1</tipoEmision><razonSocial>EMISOR SA</razonSocial><ruc>$ruc</ruc><claveAcceso>${key(codDoc, ruc, seq)}</claveAcceso>" +
        "<codDoc>$codDoc</codDoc><estab>001</estab><ptoEmi>001</ptoEmi><secuencial>$seq</secuencial><dirMatriz>Quito</dirMatriz></infoTributaria>"
    fun authorized(xml: String) = "<autorizacion><estado>AUTORIZADO</estado><numeroAutorizacion>1</numeroAutorizacion><comprobante><![CDATA[$xml]]></comprobante></autorizacion>"
    fun creditNote(issuer: String, buyer: String, invoice: String, sub: String, vat: String, total: String, seq: String = "000000001") =
        """<notaCredito id="comprobante" version="1.1.0">${trib("04", issuer, seq)}<infoNotaCredito><fechaEmision>22/12/2026</fechaEmision><tipoIdentificacionComprador>04</tipoIdentificacionComprador><razonSocialComprador>C</razonSocialComprador>
        <identificacionComprador>$buyer</identificacionComprador><codDocModificado>01</codDocModificado><numDocModificado>$invoice</numDocModificado><fechaEmisionDocSustento>20/12/2026</fechaEmisionDocSustento><totalSinImpuestos>$sub</totalSinImpuestos>
        <valorModificacion>$total</valorModificacion><totalConImpuestos><totalImpuesto><codigo>2</codigo><codigoPorcentaje>4</codigoPorcentaje><baseImponible>$sub</baseImponible><valor>$vat</valor></totalImpuesto></totalConImpuestos><motivo>Devolución</motivo></infoNotaCredito></notaCredito>"""
    /** [rows]: (número de factura de 15 dígitos, renta, IVA). */
    fun withholdingV2(issuer: String, subject: String, rows: List<Triple<String, String, String>>, seq: String = "000000001") =
        """<comprobanteRetencion id="comprobante" version="2.0.0">${trib("07", issuer, seq)}<infoCompRetencion><fechaEmision>22/12/2026</fechaEmision><tipoIdentificacionSujetoRetenido>04</tipoIdentificacionSujetoRetenido><razonSocialSujetoRetenido>S</razonSocialSujetoRetenido>
        <identificacionSujetoRetenido>$subject</identificacionSujetoRetenido><periodoFiscal>12/2026</periodoFiscal></infoCompRetencion><docsSustento>${rows.joinToString("") { (n, r, i) ->
            "<docSustento><codSustento>01</codSustento><codDocSustento>01</codDocSustento><numDocSustento>$n</numDocSustento><retenciones>${ret("1", "312", r)}${ret("2", "1", i)}</retenciones></docSustento>" }}</docsSustento></comprobanteRetencion>"""
    private fun ret(code: String, wh: String, v: String) = "<retencion><codigo>$code</codigo><codigoRetencion>$wh</codigoRetencion><baseImponible>100.00</baseImponible><porcentajeRetener>1</porcentajeRetener><valorRetenido>$v</valorRetenido></retencion>"
    fun withholdingV1(issuer: String, subject: String, invoice: String, code: String, value: String, seq: String = "000000002") =
        """<comprobanteRetencion id="comprobante" version="1.0.0">${trib("07", issuer, seq)}<infoCompRetencion><fechaEmision>22/12/2026</fechaEmision><identificacionSujetoRetenido>$subject</identificacionSujetoRetenido><periodoFiscal>12/2026</periodoFiscal></infoCompRetencion>
        <impuestos><impuesto><codigo>$code</codigo><codigoRetencion>312</codigoRetencion><baseImponible>100.00</baseImponible><porcentajeRetener>1</porcentajeRetener><valorRetenido>$value</valorRetenido><codDocSustento>01</codDocSustento><numDocSustento>$invoice</numDocSustento></impuesto></impuestos></comprobanteRetencion>"""
}

class TaxDocumentTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID(); private val seller = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val access = erpAccess(principal, InMemoryErpGrants(), audit)
    private val gl = GlService(access, InMemoryGl(), audit, DirectUnitOfWork, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
    private val arRepo = InMemoryReceivables(); private val purRepo = InMemoryPurchasing(); private val orgRepo = InMemoryOrg(); private val adj = InMemoryTaxAdjustments()
    private val ar = ReceivablesService(access, arRepo, gl, audit, DirectUnitOfWork)
    private val pur = PurchasingService(access, purRepo, InventoryService(access, InMemoryInventory(), audit, DirectUnitOfWork, gl), gl, audit, DirectUnitOfWork, ApprovalGate.None)
    private val svc = TaxDocumentService(access, orgRepo, arRepo, purRepo, adj, gl, audit, DirectUnitOfWork)
    private val mine = "1790012345001"; private val other = "0990012345001"; private val d = LocalDate.of(2026, 12, 20)
    private val f1 = "001-001-000000001"; private val f2 = "001-001-000000002"
    private suspend fun setup() { gl.seedChart(); orgRepo.insertEntity(LegalEntity(UUID.randomUUID(), tenant, "MIA", "Mía", mine, "EC", "USD", null, true)) }
    private suspend fun bal(code: String) = gl.trialBalance(null, LocalDate.of(2026, 12, 31)).also { assertTrue(it.balanced) }.rows.firstOrNull { it.code == code }?.let { it.debit - it.credit } ?: BigDecimal.ZERO
    private fun eq(e: String, a: BigDecimal) = assertEquals(0, bd(e).compareTo(a), "esperado $e, fue $a")

    @Test fun `ventas, la nota de credito y la retencion bajan la cartera y son idempotentes`() = runBlocking {
        setup(); val c = ar.createCustomer("04", other, "Cliente SA", null); val i = ar.registerInvoice(c.id, f1, d, bd("100"), bd("15"))
        val nc = SriXml.authorized(SriXml.creditNote(mine, other, f1, "20.00", "3.00", "23.00"))
        assertEquals(IntakeStatus.IMPORTED, svc.importCreditNote(nc).status); assertEquals(IntakeStatus.ALREADY_IMPORTED, svc.importCreditNote(nc).status)
        eq("92", arRepo.inv[i.id]!!.outstanding); eq("-80", bal("4.1")); eq("-12", bal("2.1.2.01"))
        val wh = SriXml.authorized(SriXml.withholdingV2(other, mine, listOf(Triple("001001000000001", "1.75", "4.50"))))
        assertEquals(IntakeStatus.IMPORTED, svc.importWithholding(wh).status); assertEquals(IntakeStatus.ALREADY_IMPORTED, svc.importWithholding(wh).status)
        eq("85.75", arRepo.inv[i.id]!!.outstanding); eq("1.75", bal("1.1.3.02")); eq("4.50", bal("1.1.3.03")); eq("85.75", bal("1.1.2.01"))
        assertEquals(2, svc.between(d, d.plusDays(5)).size)
    }

    @Test fun `compras, la nota del proveedor y la retencion emitida bajan lo que se debe`() = runBlocking {
        setup(); val s = pur.createSupplier(other, "Proveedor", null); val b = pur.registerBill(s.id, null, f1, d, bd("100"), bd("15"), "5.2.6")
        svc.importCreditNote(SriXml.authorized(SriXml.creditNote(other, mine, f1, "10.00", "1.50", "11.50")))
        svc.importWithholding(SriXml.authorized(SriXml.withholdingV1(mine, other, "001001000000001", "1", "1.00")))
        eq("102.50", purRepo.billsM[b.id]!!.outstanding); eq("-102.50", bal("2.1.1.01")); eq("90", bal("5.2.6")); eq("13.50", bal("1.1.3.01")); eq("-1", bal("2.1.2.02"))
    }

    @Test fun `una retencion sobre varias facturas se reparte y suma por factura`() = runBlocking {
        setup(); val c = ar.createCustomer("04", other, "Cliente SA", null); val a = ar.registerInvoice(c.id, f1, d, bd("100"), bd("0")); val b = ar.registerInvoice(c.id, f2, d, bd("200"), bd("0"))
        val r = svc.importWithholding(SriXml.authorized(SriXml.withholdingV2(other, mine, listOf(Triple("001001000000001", "1.00", "0.00"), Triple("001001000000002", "2.00", "0.00")))))
        assertEquals(2, r.adjustments.size); eq("99", arRepo.inv[a.id]!!.outstanding); eq("198", arRepo.inv[b.id]!!.outstanding)
    }

    @Test fun `rechaza lo que no puede aplicar con certeza`() = runBlocking {
        setup(); val c = ar.createCustomer("04", other, "Cliente SA", null); val i = ar.registerInvoice(c.id, f1, d, bd("100"), bd("15")); access.grant(seller, ErpRole.SALES)
        fun nc(inv: String = f1, sub: String = "20.00", vat: String = "3.00", total: String = "23.00") = SriXml.creditNote(mine, other, inv, sub, vat, total)
        assertThrows(GlValidationException::class.java) { runBlocking { svc.importCreditNote(nc()) } }                                             // sin autorización
        assertThrows(GlNotFoundException::class.java) { runBlocking { svc.importCreditNote(SriXml.authorized(nc(inv = f2))) } }                    // factura desconocida
        assertThrows(GlValidationException::class.java) { runBlocking { svc.importCreditNote(SriXml.authorized(nc(total = "25.00"))) } }           // no cuadra
        assertThrows(GlValidationException::class.java) { runBlocking { svc.importWithholding(SriXml.authorized(SriXml.withholdingV1(other, mine, "001001000000001", "6", "5.00"))) } }   // ISD
        assertThrows(GlValidationException::class.java) { runBlocking { svc.importCreditNote(SriXml.authorized(SriXml.creditNote(other, "0190012345001", f1, "1.00", "0.00", "1.00"))) } } // ajeno
        principal.principal = AuthenticatedPrincipal(seller, tenant, "MEMBER")
        assertThrows(GlForbiddenException::class.java) { runBlocking { svc.importWithholding(SriXml.authorized(SriXml.withholdingV1(other, mine, "001001000000001", "1", "1.00"))) } }     // quien factura no liquida
        eq("115", arRepo.inv[i.id]!!.outstanding)
    }
}
