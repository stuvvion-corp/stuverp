package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.receivables.*
import org.stuvvion.stuverp.core.port.output.receivables.ReceivablesRepositoryPort
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class InMemoryReceivables : ReceivablesRepositoryPort {
    val cs = mutableListOf<Customer>(); val inv = mutableMapOf<UUID, SalesInvoice>(); val recs = mutableListOf<Receipt>()
    override suspend fun insertCustomer(c: Customer) = if (cs.any { it.tenantId == c.tenantId && it.identification == c.identification }) false else { cs += c; true }
    override suspend fun customers(tenantId: UUID) = cs.filter { it.tenantId == tenantId }
    override suspend fun customer(tenantId: UUID, id: UUID, lock: Boolean) = cs.firstOrNull { it.tenantId == tenantId && it.id == id }
    override suspend fun insertInvoice(i: SalesInvoice) = if (inv.values.any { it.tenantId == i.tenantId && it.customerId == i.customerId && it.number == i.number }) false else { inv[i.id] = i; true }
    override suspend fun invoiceBySource(tenantId: UUID, source: String, sourceRef: String) = inv.values.firstOrNull { it.tenantId == tenantId && it.source == source && it.sourceRef == sourceRef }
    override suspend fun invoice(tenantId: UUID, id: UUID, lock: Boolean) = inv[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun invoiceByNumber(tenantId: UUID, customerId: UUID, number: String) = inv.values.firstOrNull { it.tenantId == tenantId && it.customerId == customerId && it.number == number }
    override suspend fun invoices(tenantId: UUID, customerId: UUID?, openOnly: Boolean) = inv.values.filter { it.tenantId == tenantId && (customerId == null || it.customerId == customerId) && (!openOnly || it.outstanding.signum() > 0) }
    override suspend fun invoicesBetween(tenantId: UUID, from: LocalDate, to: LocalDate) = inv.values.filter { it.tenantId == tenantId && it.issueDate in from..to }
    override suspend fun outstandingOf(tenantId: UUID, customerId: UUID) = inv.values.filter { it.tenantId == tenantId && it.customerId == customerId }.fold(BigDecimal.ZERO) { s, i -> s + i.outstanding }
    override suspend fun setInvoicePaid(tenantId: UUID, id: UUID, paid: BigDecimal) { inv[id] = inv[id]!!.copy(paid = paid) }
    override suspend fun insertReceipt(r: Receipt) { recs += r }
}

/** Genera una cédula ecuatoriana válida (módulo 10) a partir de 9 dígitos. */
fun validCedula(base9: String): String {
    val sum = base9.indices.sumOf { i -> val m = base9[i].digitToInt() * (if (i % 2 == 0) 2 else 1); if (m > 9) m - 9 else m }
    return base9 + ((10 - sum % 10) % 10)
}

class ReceivablesTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID(); private val sam = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val grants = InMemoryErpGrants(); private val access = erpAccess(principal, grants, audit)
    private val glRepo = InMemoryGl()
    private val gl = GlService(access, glRepo, audit, DirectUnitOfWork, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
    private val ar = ReceivablesService(access, InMemoryReceivables(), gl, audit, DirectUnitOfWork)
    private val d = LocalDate.of(2026, 12, 10)
    private val ced = validCedula("171003406")
    private suspend fun bal(code: String): BigDecimal {
        val prev = principal.principal; principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER")
        try { return gl.trialBalance(null, d.plusDays(90)).rows.firstOrNull { it.code == code }?.let { it.debit - it.credit } ?: BigDecimal.ZERO } finally { principal.principal = prev }
    }

    @Test fun `validacion de identificaciones ecuatorianas`() = runBlocking {
        assertTrue(ArRules.validCedula(ced)); assertFalse(ArRules.validCedula(ced.dropLast(1) + ((ced.last().digitToInt() + 1) % 10)))
        assertFalse(ArRules.validCedula("9910034065"))                                    // provincia inexistente
        ar.createCustomer("05", ced, "Ana Pérez", "ana@x.ec"); ar.createCustomer("04", ced + "001", "Ana Pérez SA", null)
        ar.createCustomer("07", ArRules.CONSUMER_FINAL_ID, "Consumidor Final", null)
        assertThrows(GlValidationException::class.java) { runBlocking { ar.createCustomer("05", "1710034066", "x", null) } }
        assertThrows(GlValidationException::class.java) { runBlocking { ar.createCustomer("04", ced + "000", "x", null) } }
        assertThrows(GlValidationException::class.java) { runBlocking { ar.createCustomer("07", "1234567890123", "x", null) } }
        assertThrows(GlConflictException::class.java) { runBlocking { ar.createCustomer("05", ced, "dup", null) } }
        Unit
    }

    @Test fun `venta a credito asienta clientes ventas e IVA y el cobro lo cancela, idempotente por origen`() = runBlocking {
        gl.seedChart(); val c = ar.createCustomer("05", ced, "Ana", null, creditDays = 30)
        val i = ar.registerInvoice(c.id, "001-001-000000001", d, bd("100"), bd("15"), "EINVOICE", "2212202601179000000000110010010000000011234567811")
        assertEquals(d.plusDays(30), i.dueDate)
        assertEquals(i.id, ar.registerInvoice(c.id, "otra", d, bd("100"), bd("15"), "EINVOICE", "2212202601179000000000110010010000000011234567811").id)   // reintento del mismo comprobante
        assertEquals(1, ar.invoices().size)
        assertEquals(0, bd("115").compareTo(bal("1.1.2.01"))); assertEquals(0, bd("-100").compareTo(bal("4.1"))); assertEquals(0, bd("-15").compareTo(bal("2.1.2.01")))
        assertEquals(InvoiceStatus.PARTIAL, ar.collect(i.id, bd("40"), d.plusDays(5)).status)
        assertEquals(0, bd("75").compareTo(bal("1.1.2.01"))); assertEquals(0, bd("40").compareTo(bal("1.1.1.02")))
        assertThrows(GlConflictException::class.java) { runBlocking { ar.collect(i.id, bd("75.01"), d) } }
        assertEquals(InvoiceStatus.PAID, ar.collect(i.id, bd("75"), d).status)
        Unit
    }

    @Test fun `cupo de credito, separacion facturar-cobrar y antiguedad de cartera`() = runBlocking {
        gl.seedChart(); val c = ar.createCustomer("05", ced, "Ana", null, creditDays = 0, creditLimit = bd("200"))
        ar.registerInvoice(c.id, "A", LocalDate.of(2026, 9, 1), bd("100"), bd("0"))
        val b = ar.registerInvoice(c.id, "B", LocalDate.of(2026, 12, 1), bd("90"), bd("0"))
        assertThrows(GlConflictException::class.java) { runBlocking { ar.registerInvoice(c.id, "C", d, bd("10.01"), bd("0")) } }          // 190 + 10.01 > 200
        val r = ar.aging(LocalDate.of(2026, 12, 22)).single(); assertEquals(0, bd("90").compareTo(r.d1to30)); assertEquals(0, bd("100").compareTo(r.over90))
        access.grant(sam, ErpRole.SALES)
        principal.principal = AuthenticatedPrincipal(sam, tenant, "MEMBER")
        ar.registerInvoice(c.id, "D", d, bd("5"), bd("0"))                                 // el vendedor factura…
        assertThrows(GlForbiddenException::class.java) { runBlocking { ar.collect(b.id, bd("1"), d) } }   // …pero no cobra
        assertThrows(GlForbiddenException::class.java) { runBlocking { gl.accounts() } }
        Unit
    }
}
