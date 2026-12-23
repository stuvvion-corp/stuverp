package org.stuvvion.stuverp.approval

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.approval.*
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.port.output.approval.ApprovalRepositoryPort
import org.stuvvion.stuverp.core.service.approval.ApprovalService
import org.stuvvion.stuverp.gl.InMemoryErpGrants
import org.stuvvion.stuverp.gl.erpAccess
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import org.stuvvion.stuverp.core.service.purchasing.NewPoLine
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService
import org.stuvvion.stuverp.gl.InMemoryGl
import org.stuvvion.stuverp.gl.InMemoryInventory
import org.stuvvion.stuverp.gl.InMemoryPurchasing
import java.math.BigDecimal
import java.time.LocalDate
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class InMemoryApprovals : ApprovalRepositoryPort {
    val rules = mutableListOf<ApprovalRule>(); val reqs = mutableMapOf<UUID, ApprovalRequest>()
    override suspend fun upsertRule(r: ApprovalRule) { rules.removeAll { it.tenantId == r.tenantId && it.documentType == r.documentType && it.step == r.step }; rules += r }
    override suspend fun rules(tenantId: UUID, documentType: String?) = rules.filter { it.tenantId == tenantId && (documentType == null || it.documentType == documentType) }
    override suspend fun deleteRule(tenantId: UUID, id: UUID) = rules.removeAll { it.tenantId == tenantId && it.id == id }
    override suspend fun insertRequest(r: ApprovalRequest) =
        if (reqs.values.any { it.tenantId == r.tenantId && it.documentType == r.documentType && it.documentId == r.documentId && it.status == ApprovalStatus.PENDING }) false else { reqs[r.id] = r; true }
    override suspend fun request(tenantId: UUID, id: UUID, lock: Boolean) = reqs[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun requests(tenantId: UUID, status: ApprovalStatus?, documentType: String?, limit: Int) =
        reqs.values.filter { it.tenantId == tenantId && (status == null || it.status == status) && (documentType == null || it.documentType == documentType) }.take(limit)
    override suspend fun latestFor(tenantId: UUID, documentType: String, documentId: UUID) =
        reqs.values.filter { it.tenantId == tenantId && it.documentType == documentType && it.documentId == documentId }.maxByOrNull { it.createdAt }
    override suspend fun decideStep(requestId: UUID, step: Int, by: UUID, decision: Decision, comment: String?, at: Instant) {
        val r = reqs[requestId]!!; reqs[requestId] = r.copy(steps = r.steps.map { if (it.step == step) it.copy(decision = decision, decidedBy = by, comment = comment, decidedAt = at) else it })
    }
    override suspend fun setStatus(tenantId: UUID, id: UUID, status: ApprovalStatus) { reqs[id] = reqs[id]!!.copy(status = status) }
}

class ApprovalTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID()
    private val seller = UUID.randomUUID(); private val acc = UUID.randomUUID(); private val ctl = UUID.randomUUID(); private val audit2 = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val access = erpAccess(principal, InMemoryErpGrants(), audit)
    private val svc = ApprovalService(access, InMemoryApprovals(), audit, DirectUnitOfWork, Clock.fixed(Instant.parse("2026-12-23T12:00:00Z"), ZoneOffset.UTC))
    private fun asUser(u: UUID, t: UUID = tenant) { principal.principal = AuthenticatedPrincipal(u, t, "MEMBER") }
    private suspend fun setup() {
        access.grant(seller, ErpRole.SALES); access.grant(acc, ErpRole.ACCOUNTANT); access.grant(ctl, ErpRole.FINANCE_CONTROLLER); access.grant(audit2, ErpRole.ERP_AUDITOR)
        asUser(ctl); svc.setRule("expense", 1, bd("0"), "ACCOUNTANT"); svc.setRule("EXPENSE", 2, bd("5000"), "FINANCE_CONTROLLER")
    }

    @Test fun `un monto alto exige dos pasos con roles y personas distintas`() = runBlocking {
        setup(); asUser(seller); val r = svc.submit("EXPENSE", UUID.randomUUID(), bd("8000"), "Compra de equipos")
        assertEquals(ApprovalStatus.PENDING, r.status); assertEquals(2, r.steps.size)
        assertThrows(GlForbiddenException::class.java) { runBlocking { svc.approve(r.id, null) } }                    // solicitante
        asUser(ctl); assertThrows(GlForbiddenException::class.java) { runBlocking { svc.approve(r.id, null) } }        // paso 1 es de ACCOUNTANT
        asUser(acc); assertEquals(1, svc.myInbox().size)
        assertEquals(ApprovalStatus.PENDING, svc.approve(r.id, "ok").status); assertTrue(svc.myInbox().isEmpty())
        asUser(ctl); assertEquals(1, svc.myInbox().size); assertEquals(ApprovalStatus.APPROVED, svc.approve(r.id, null).status)
        assertThrows(GlConflictException::class.java) { runBlocking { svc.approve(r.id, null) } }                      // ya cerrada
        assertEquals(ApprovalStatus.APPROVED, svc.statusOf("EXPENSE", r.documentId)!!.status)
        assertTrue(audit.events.any { it.action == "WF_STEP_APPROVED" })
        Unit
    }

    @Test fun `monto bajo usa un solo paso, rechazo exige comentario y una persona no aprueba dos pasos`() = runBlocking {
        setup(); asUser(seller); val low = svc.submit("EXPENSE", UUID.randomUUID(), bd("100"), "Papelería"); assertEquals(1, low.steps.size)
        asUser(acc); val rej = svc.approve(low.id, null); assertEquals(ApprovalStatus.APPROVED, rej.status)
        asUser(seller); val hi = svc.submit("EXPENSE", UUID.randomUUID(), bd("9000"), "Activo")
        asUser(acc); assertThrows(GlValidationException::class.java) { runBlocking { svc.reject(hi.id, " ") } }
        svc.approve(hi.id, null)
        // OWNER decide el paso 2 siendo distinto de quien aprobó el paso 1; una persona con ambos roles no puede repetir
        principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER"); access.grant(acc, ErpRole.FINANCE_CONTROLLER); asUser(acc)
        assertThrows(GlForbiddenException::class.java) { runBlocking { svc.approve(hi.id, null) } }
        asUser(ctl); val done = svc.reject(hi.id, "sin presupuesto"); assertEquals(ApprovalStatus.REJECTED, done.status)
        Unit
    }

    @Test fun `sin regla se aprueba solo, no se duplica lo pendiente, se cancela y se aisla por tenant y permisos`() = runBlocking {
        setup(); asUser(seller); val none = svc.submit("OTRO", UUID.randomUUID(), bd("1"), "sin regla"); assertEquals(ApprovalStatus.APPROVED, none.status)
        val doc = UUID.randomUUID(); val p = svc.submit("EXPENSE", doc, bd("50"), "x")
        assertThrows(GlConflictException::class.java) { runBlocking { svc.submit("EXPENSE", doc, bd("50"), "x") } }
        assertEquals(ApprovalStatus.CANCELLED, svc.cancel(p.id).status); svc.submit("EXPENSE", doc, bd("50"), "reenvío")
        asUser(audit2); assertTrue(svc.list(null, null).isNotEmpty())
        assertThrows(GlForbiddenException::class.java) { runBlocking { svc.submit("EXPENSE", UUID.randomUUID(), bd("1"), "x") } }             // auditor no envía
        assertThrows(GlForbiddenException::class.java) { runBlocking { svc.setRule("EXPENSE", 3, bd("1"), "SALES") } }
        principal.principal = AuthenticatedPrincipal(owner, UUID.randomUUID(), "OWNER"); assertTrue(svc.list(null, null).isEmpty()); assertThrows(GlNotFoundException::class.java) { runBlocking { svc.get(p.id) } }
        Unit
    }

    @Test fun `la orden de compra no se aprueba sin la aprobacion configurada cuando hay regla`() = runBlocking {
        setup()
        val clock = Clock.fixed(Instant.parse("2026-12-23T12:00:00Z"), ZoneOffset.UTC)
        val gl = GlService(access, InMemoryGl(), audit, DirectUnitOfWork, clock); val inv = InventoryService(access, InMemoryInventory(), audit, DirectUnitOfWork, gl)
        val pur = PurchasingService(access, InMemoryPurchasing(), inv, gl, audit, DirectUnitOfWork, svc)
        principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER"); access.grant(seller, ErpRole.PURCHASER); val it = inv.createItem("A", "a", "UN", BigDecimal.ZERO)
        asUser(ctl); svc.setRule("PURCHASE_ORDER", 1, bd("1000"), "ACCOUNTANT")
        asUser(seller); val s = pur.createSupplier("1790012345001", "Prov", null)
        val big = pur.createOrder(s.id, LocalDate.of(2026, 12, 23), listOf(NewPoLine(it.id, bd("10"), bd("500"))))      // 5000 ≥ 1000
        val small = pur.createOrder(s.id, LocalDate.of(2026, 12, 23), listOf(NewPoLine(it.id, bd("1"), bd("10"))))      // 10 < 1000
        asUser(ctl); assertThrows(GlConflictException::class.java) { runBlocking { pur.approve(big.id) } }                // sin solicitud aprobada
        assertEquals("APPROVED", pur.approve(small.id).status.name)                                                      // bajo el umbral: sin bloqueo
        asUser(seller); val req = svc.submit("PURCHASE_ORDER", big.id, big.total, "OC ${big.number}")
        asUser(ctl); assertThrows(GlConflictException::class.java) { runBlocking { pur.approve(big.id) } }                // pendiente
        asUser(acc); svc.approve(req.id, null)
        asUser(ctl); assertEquals("APPROVED", pur.approve(big.id).status.name)
        Unit
    }
}
