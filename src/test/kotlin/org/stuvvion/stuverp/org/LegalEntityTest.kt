package org.stuvvion.stuverp.org

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.org.Branch
import org.stuvvion.stuverp.core.model.org.LegalEntity
import org.stuvvion.stuverp.core.port.output.org.OrgRepositoryPort
import org.stuvvion.stuverp.core.service.org.LegalEntityService
import org.stuvvion.stuverp.gl.InMemoryErpGrants
import org.stuvvion.stuverp.gl.erpAccess
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import java.util.UUID

class InMemoryOrg : OrgRepositoryPort {
    val e = mutableMapOf<UUID, LegalEntity>(); val b = mutableListOf<Branch>()
    override suspend fun insertEntity(e: LegalEntity) =
        if (this.e.values.any { it.tenantId == e.tenantId && (it.code == e.code || (it.countryCode == e.countryCode && it.taxId == e.taxId)) }) false else { this.e[e.id] = e; true }
    override suspend fun entity(tenantId: UUID, id: UUID) = e[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun entities(tenantId: UUID) = e.values.filter { it.tenantId == tenantId }.sortedBy { it.code }
    override suspend fun setEntityActive(tenantId: UUID, id: UUID, active: Boolean) { e[id] = e[id]!!.copy(active = active) }
    override suspend fun insertBranch(b: Branch) = if (this.b.any { it.legalEntityId == b.legalEntityId && it.code == b.code }) false else { this.b += b; true }
    override suspend fun branches(tenantId: UUID, legalEntityId: UUID) = b.filter { it.tenantId == tenantId && it.legalEntityId == legalEntityId }
}

class LegalEntityTest {
    private val t1 = UUID.randomUUID(); private val t2 = UUID.randomUUID(); private val owner = UUID.randomUUID(); private val aud = UUID.randomUUID(); private val acc = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, t1, "OWNER"))
    private val audit = InMemoryAudit(); private val access = erpAccess(principal, InMemoryErpGrants(), audit)
    private val svc = LegalEntityService(access, InMemoryOrg(), audit, DirectUnitOfWork)
    private fun who(u: UUID, t: UUID, r: String) { principal.principal = AuthenticatedPrincipal(u, t, r) }

    @Test fun `crea holding con filial y sucursal, valida el RUC y evita duplicados`() = runBlocking {
        val h = svc.createEntity("hold", "Holding SA", "1790012345001", "ec", "usd", null)
        assertEquals("HOLD", h.code); assertEquals("EC", h.countryCode)
        val f = svc.createEntity("F1", "Filial SA", "0990012345001", "EC", "USD", h.id); assertEquals(h.id, f.parentId)
        assertThrows(GlConflictException::class.java) { runBlocking { svc.createEntity("F2", "Otra", "0990012345001", "EC", "USD", null) } }   // mismo RUC
        assertThrows(GlConflictException::class.java) { runBlocking { svc.createEntity("F1", "Otra", "0990012345002", "EC", "USD", null) } }   // mismo código
        assertThrows(GlValidationException::class.java) { runBlocking { svc.createEntity("XX", "XX", "123", "EC", "USD", null) } }
        assertThrows(GlValidationException::class.java) { runBlocking { svc.createEntity("XX", "XX", "9990012345001", "EC", "USD", null) } }      // provincia 99
        assertThrows(GlNotFoundException::class.java) { runBlocking { svc.createEntity("XX", "XX", "1790012345999", "EC", "USD", UUID.randomUUID()) } }
        val br = svc.createBranch(f.id, "uio", "Quito"); assertEquals("UIO", br.code)
        assertThrows(GlConflictException::class.java) { runBlocking { svc.createBranch(f.id, "UIO", "Otra") } }
        svc.setActive(f.id, false)
        assertThrows(GlConflictException::class.java) { runBlocking { svc.createBranch(f.id, "GYE", "Guayaquil") } }
        assertEquals(2, svc.entities().size); assertEquals(1, svc.branches(f.id).size)
        assertTrue(audit.events.any { it.action == "ORG_ENTITY_CREATED" } && audit.events.any { it.action == "ORG_BRANCH_CREATED" })
        Unit
    }

    @Test fun `aislamiento entre tenants y permisos por rol`() = runBlocking {
        val e = svc.createEntity("AA", "A SA", "1790012345001", "EC", "USD", null)
        access.grant(aud, ErpRole.ERP_AUDITOR); access.grant(acc, ErpRole.ACCOUNTANT)
        who(aud, t1, "MEMBER"); assertEquals(1, svc.entities().size)
        assertThrows(GlForbiddenException::class.java) { runBlocking { svc.createEntity("BB", "BB", "1790012345002", "EC", "USD", null) } }   // auditor solo lee
        who(acc, t1, "MEMBER"); assertThrows(GlForbiddenException::class.java) { runBlocking { svc.createEntity("BB", "BB", "1790012345002", "EC", "USD", null) } }
        who(owner, t2, "OWNER"); assertTrue(svc.entities().isEmpty())                              // otro tenant no ve nada
        assertThrows(GlNotFoundException::class.java) { runBlocking { svc.branches(e.id) } }
        assertThrows(GlNotFoundException::class.java) { runBlocking { svc.setActive(e.id, false) } }
        Unit
    }
}
