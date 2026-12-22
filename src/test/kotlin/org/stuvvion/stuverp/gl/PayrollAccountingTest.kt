package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.payroll.*
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.payrollacct.PayrollAccountingService
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import org.stuvvion.stuverp.hr.InMemoryPayroll
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class PayrollAccountingTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID(); private val ann = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val grants = InMemoryErpGrants(); private val access = erpAccess(principal, grants, audit)
    private val glRepo = InMemoryGl()
    private val gl = GlService(access, glRepo, audit, DirectUnitOfWork, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
    private val pay = InMemoryPayroll()
    private val svc = PayrollAccountingService(access, pay, gl, DirectUnitOfWork)

    private fun run(status: RunStatus) = PayrollRun(UUID.randomUUID(), tenant, LocalDate.of(2026, 11, 1), status, 1, bd("1000"), bd("890.55"), bd("1343.35"), owner, Instant.now(), null, null, 1, Instant.now())
    /** Salario 1000: IESS personal 94.5, IR 10, otro descuento 5 → neto 890.5; patronal 111.5; provisiones 13º 83.33, 14º 33.33 (mensual 0), reserva 83.33, vacaciones 41.67. */
    private fun line(r: PayrollRun) = PayrollLine(UUID.randomUUID(), tenant, r.id, UUID.randomUUID(), bd("30"), bd("1000.00"), bd("109.50"), bd("890.50"), bd("1353.33"),
        listOf(PayrollEntry("SALARY", EntryKind.EARNING, bd("1000.00")), PayrollEntry("IESS_PERSONAL", EntryKind.DEDUCTION, bd("94.50")), PayrollEntry("IESS_EMPLOYER", EntryKind.EMPLOYER, bd("111.50")),
            PayrollEntry("THIRTEENTH", EntryKind.PROVISION, bd("83.33")), PayrollEntry("FOURTEENTH", EntryKind.PROVISION, bd("33.33")), PayrollEntry("RESERVE_FUND", EntryKind.PROVISION, bd("83.33")),
            PayrollEntry("VACATION", EntryKind.PROVISION, bd("41.67")), PayrollEntry("INCOME_TAX", EntryKind.DEDUCTION, bd("10.00")), PayrollEntry("LOAN", EntryKind.DEDUCTION, bd("5.00"))), emptyMap(), emptyList())
    private suspend fun seeded(status: RunStatus = RunStatus.APPROVED): PayrollRun { gl.seedChart(); val r = run(status); pay.insertRun(r); pay.replaceLines(tenant, r.id, listOf(line(r))); return r }
    private suspend fun bal(code: String) = gl.trialBalance(null, LocalDate.of(2026, 12, 31)).rows.firstOrNull { it.code == code }?.let { it.debit - it.credit } ?: BigDecimal.ZERO

    @Test fun `un rol aprobado se asienta cuadrado, con cada obligacion en su cuenta, y es idempotente`() = runBlocking {
        val r = seeded(); val p = svc.post(r.id)
        assertNotNull(p.entry); val again = svc.post(r.id); assertEquals(p.entry!!.id, again.entry!!.id)
        assertEquals(1, glRepo.entries.size)
        assertTrue(gl.trialBalance(null, LocalDate.of(2026, 12, 31)).balanced)
        assertEquals(0, bd("1241.66").compareTo(bal("5.2.1")))      // 1000 + 83.33 + 33.33 + 83.33 + 41.67
        assertEquals(0, bd("111.50").compareTo(bal("5.2.2")))
        assertEquals(0, bd("-890.50").compareTo(bal("2.1.3.01"))); assertEquals(0, bd("-206.00").compareTo(bal("2.1.3.02")))   // 94.50 + 111.50
        assertEquals(0, bd("-10.00").compareTo(bal("2.1.2.02"))); assertEquals(0, bd("-5.00").compareTo(bal("2.1.3.07")))
        assertEquals(0, bd("-83.33").compareTo(bal("2.1.3.03"))); assertEquals(0, bd("-33.33").compareTo(bal("2.1.3.04")))
        assertEquals(0, bd("-83.33").compareTo(bal("2.1.3.08"))); assertEquals(0, bd("-41.67").compareTo(bal("2.1.3.05")))
        Unit
    }

    @Test fun `no se asienta un rol sin aprobar y contabilidad es un permiso aparte`() = runBlocking {
        val draft = seeded(RunStatus.CALCULATED)
        assertThrows(GlConflictException::class.java) { runBlocking { svc.post(draft.id) } }
        assertThrows(GlNotFoundException::class.java) { runBlocking { svc.post(UUID.randomUUID()) } }
        principal.principal = AuthenticatedPrincipal(ann, tenant, "MEMBER")
        assertThrows(GlForbiddenException::class.java) { runBlocking { svc.post(draft.id) } }
        access.let { principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER"); it.grant(ann, ErpRole.ACCOUNTANT) }
        principal.principal = AuthenticatedPrincipal(ann, tenant, "MEMBER")
        val approved = run(RunStatus.APPROVED).let { pay.insertRun(it); pay.replaceLines(tenant, it.id, listOf(line(it))); it }
        assertNotNull(svc.post(approved.id).entry)                        // el contador sí
        Unit
    }
}
