package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.org.LegalEntity
import org.stuvvion.stuverp.core.port.output.approval.ApprovalGate
import org.stuvvion.stuverp.core.port.output.intake.*
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.intake.*
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import org.stuvvion.stuverp.org.InMemoryOrg
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class InMemoryInbox : InboxRepositoryPort {
    val rows = mutableListOf<InboxEntry>()
    override suspend fun insert(e: InboxEntry) { rows += e }
    override suspend fun importedBySha(tenantId: UUID, sha256: String) = rows.firstOrNull { it.tenantId == tenantId && it.sha256 == sha256 && it.status in setOf(InboxStatus.IMPORTED, InboxStatus.ALREADY_IMPORTED) }
    override suspend fun recent(tenantId: UUID, status: InboxStatus?, limit: Int) = rows.filter { it.tenantId == tenantId && (status == null || it.status == status) }.reversed().take(limit)
}

class DocumentInboxTest {
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID(); private val seller = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val access = erpAccess(principal, InMemoryErpGrants(), audit)
    private val clock = Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC)
    private val gl = GlService(access, InMemoryGl(), audit, DirectUnitOfWork, clock)
    private val arRepo = InMemoryReceivables(); private val purRepo = InMemoryPurchasing()
    private val ar = ReceivablesService(access, arRepo, gl, audit, DirectUnitOfWork)
    private val pur = PurchasingService(access, purRepo, InventoryService(access, InMemoryInventory(), audit, DirectUnitOfWork, gl), gl, audit, DirectUnitOfWork, ApprovalGate.None)
    private val orgRepo = InMemoryOrg(); private val inboxRepo = InMemoryInbox()
    private val svc = DocumentInboxService(access, SalesIntakeService(access, ar, orgRepo, DirectUnitOfWork), PurchaseIntakeService(access, pur, DirectUnitOfWork),
        TaxDocumentService(access, orgRepo, arRepo, purRepo, InMemoryTaxAdjustments(), gl, audit, DirectUnitOfWork), orgRepo, inboxRepo, clock)

    private val mine = "1790012345001"; private val other = "0990012345001"
    private fun key(ruc: String, seq: String) = "22122026" + "01" + ruc + "1" + "001001" + seq + "12345678" + "1" + "0"
    private fun xml(emisor: String, buyer: String, buyerType: String, seq: String): String {
        val f = """<?xml version="1.0" encoding="UTF-8"?><factura id="comprobante" version="1.1.0"><infoTributaria><ambiente>1</ambiente><razonSocial>EMISOR SA</razonSocial><ruc>$emisor</ruc><claveAcceso>${key(emisor, seq)}</claveAcceso><codDoc>01</codDoc>
            <estab>001</estab><ptoEmi>001</ptoEmi><secuencial>$seq</secuencial></infoTributaria><infoFactura><fechaEmision>22/12/2026</fechaEmision><tipoIdentificacionComprador>$buyerType</tipoIdentificacionComprador>
            <razonSocialComprador>COMPRADOR SA</razonSocialComprador><identificacionComprador>$buyer</identificacionComprador><totalSinImpuestos>100.00</totalSinImpuestos>
            <totalConImpuestos><totalImpuesto><codigo>2</codigo><codigoPorcentaje>4</codigoPorcentaje><baseImponible>100.00</baseImponible><valor>15.00</valor></totalImpuesto></totalConImpuestos><importeTotal>115.00</importeTotal></infoFactura></factura>"""
        return """<autorizacion><estado>AUTORIZADO</estado><numeroAutorizacion>${key(emisor, seq)}</numeroAutorizacion><comprobante><![CDATA[$f]]></comprobante></autorizacion>"""
    }

    @Test fun `clasifica ventas y compras por el RUC de la organizacion, no reimporta y aisla errores por archivo`() = runBlocking {
        gl.seedChart()
        val sale = xml(mine, "0999999999001", "04", "000000001"); val buy = xml(other, mine, "04", "000000002"); val foreign = xml(other, "1710034065", "05", "000000003")
        assertEquals(InboxStatus.NEEDS_REVIEW, svc.process(listOf(InboxItem("v.xml", sale))).single().status)                       // sin empresas registradas no adivina
        orgRepo.insertEntity(LegalEntity(UUID.randomUUID(), tenant, "MIA", "Mi Empresa", mine, "EC", "USD", null, true))
        val r = svc.process(listOf(InboxItem("venta.xml", sale), InboxItem("compra.xml", buy), InboxItem("ajena.xml", foreign), InboxItem("roto.xml", "<no-es-xml")))
        assertEquals(listOf(InboxKind.SALES_INVOICE, InboxKind.PURCHASE_INVOICE, InboxKind.UNKNOWN, InboxKind.UNKNOWN), r.map { it.kind })
        assertEquals(listOf(InboxStatus.IMPORTED, InboxStatus.IMPORTED, InboxStatus.NEEDS_REVIEW, InboxStatus.FAILED), r.map { it.status })
        assertEquals(1, ar.invoices().size); assertEquals(1, pur.bills().size)
        val again = svc.process(listOf(InboxItem("venta-copia.xml", sale), InboxItem("compra.xml", buy)))
        assertEquals(listOf(InboxStatus.DUPLICATE_FILE, InboxStatus.DUPLICATE_FILE), again.map { it.status }); assertEquals(1, ar.invoices().size); assertEquals(1, pur.bills().size)
        assertEquals(2, svc.recent(InboxStatus.IMPORTED).size)
        val docs = svc.process(listOf(InboxItem("nc.xml", SriXml.authorized(SriXml.creditNote(mine, "0999999999001", "001-001-000000001", "20.00", "3.00", "23.00"))),
            InboxItem("ret.xml", SriXml.authorized(SriXml.withholdingV2("0999999999001", mine, listOf(Triple("001001000000001", "1.00", "2.00")))))))
        assertEquals(listOf(InboxKind.CREDIT_NOTE, InboxKind.WITHHOLDING), docs.map { it.kind }); assertTrue(docs.all { it.status == InboxStatus.IMPORTED })
        assertEquals(0, java.math.BigDecimal("89.00").compareTo(ar.invoices().single().outstanding))
        Unit
    }

    @Test fun `exige permisos de cada lado y valida el lote`() = runBlocking {
        orgRepo.insertEntity(LegalEntity(UUID.randomUUID(), tenant, "MIA", "Mi Empresa", mine, "EC", "USD", null, true)); gl.seedChart()
        access.grant(seller, ErpRole.SALES); principal.principal = AuthenticatedPrincipal(seller, tenant, "MEMBER")
        val r = svc.process(listOf(InboxItem("v.xml", xml(mine, "0999999999001", "04", "000000010")), InboxItem("c.xml", xml(other, mine, "04", "000000011"))))
        assertEquals(listOf(InboxStatus.IMPORTED, InboxStatus.FAILED), r.map { it.status })                                         // SALES no tiene PUR_WRITE
        assertThrows(GlValidationException::class.java) { runBlocking { svc.process(emptyList()) } }
        assertEquals(2, svc.recent(null).size)
        Unit
    }
}
