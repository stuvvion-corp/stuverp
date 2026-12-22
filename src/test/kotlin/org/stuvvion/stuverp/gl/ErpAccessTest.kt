package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.gl.PostEntryCommand
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class ErpAccessTest {
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID(); private val bob = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryErpGrants(); private val audit = InMemoryAudit()
    private val access = erpAccess(principal, grants, audit)
    private val glRepo = InMemoryGl()
    private val gl = GlService(access, glRepo, audit, DirectUnitOfWork, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
    private val inv = InventoryService(access, InMemoryInventory(), audit, DirectUnitOfWork, gl)
    private fun asBob() { principal.principal = AuthenticatedPrincipal(bob, tenant, "MEMBER") }
    private fun asOwner() { principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER") }

    @Test fun `sin roles no hay acceso a nada, y roles desconocidos o de otro tenant no otorgan nada`() = runBlocking {
        asBob()
        assertThrows(GlForbiddenException::class.java) { runBlocking { gl.accounts() } }
        assertThrows(GlForbiddenException::class.java) { runBlocking { inv.stock() } }
        grants.rows += org.stuvvion.stuverp.core.model.erp.ErpRoleGrant(UUID.randomUUID(), bob, ErpRole.FINANCE_CONTROLLER, owner, Instant.now()) // otro tenant
        assertThrows(GlForbiddenException::class.java) { runBlocking { gl.accounts() } }
        Unit
    }

    @Test fun `separacion de funciones - el contador asienta pero no cierra, el bodeguero no toca la contabilidad`() = runBlocking {
        asOwner(); gl.seedChart(); access.grant(bob, ErpRole.ACCOUNTANT)
        asBob()
        val cash = glRepo.accountByCode(tenant, "1.1.1.01")!!.id; val rev = glRepo.accountByCode(tenant, "4.1")!!.id
        gl.post(PostEntryCommand(LocalDate.of(2026, 12, 10), "venta", listOf(JournalLine(cash, BigDecimal("5"), BigDecimal.ZERO), JournalLine(rev, BigDecimal.ZERO, BigDecimal("5")))))
        assertThrows(GlForbiddenException::class.java) { runBlocking { gl.closePeriod(2026, 12) } }
        assertThrows(GlForbiddenException::class.java) { runBlocking { inv.createItem("A", "a", "u", BigDecimal.ZERO) } } // el contador no maneja bodega
        asOwner(); access.grant(bob, ErpRole.FINANCE_CONTROLLER); asBob(); gl.closePeriod(2026, 12)
        Unit
    }

    @Test fun `bodeguero opera inventario pero no la contabilidad y el auditor solo lee`() = runBlocking {
        asOwner(); gl.seedChart(); access.grant(bob, ErpRole.WAREHOUSE_MANAGER); asBob()
        inv.createWarehouse("A", "Principal"); assertEquals(1, inv.warehouses().size)
        assertThrows(GlForbiddenException::class.java) { runBlocking { gl.accounts() } }
        asOwner(); access.revoke(bob, ErpRole.WAREHOUSE_MANAGER); access.grant(bob, ErpRole.ERP_AUDITOR); asBob()
        assertTrue(gl.accounts().isNotEmpty()); assertEquals(1, inv.warehouses().size)
        assertThrows(GlForbiddenException::class.java) { runBlocking { gl.seedChart() } }
        assertThrows(GlForbiddenException::class.java) { runBlocking { inv.createWarehouse("B", "x") } }
        Unit
    }

    @Test fun `solo el OWNER administra accesos y nadie se asigna roles a si mismo`() = runBlocking {
        asOwner(); access.grant(bob, ErpRole.FINANCE_CONTROLLER)
        assertThrows(GlConflictException::class.java) { runBlocking { access.grant(bob, ErpRole.FINANCE_CONTROLLER) } }
        asBob()
        assertThrows(GlForbiddenException::class.java) { runBlocking { access.grant(UUID.randomUUID(), ErpRole.ERP_AUDITOR) } }
        assertThrows(GlForbiddenException::class.java) { runBlocking { access.list() } }
        asOwner()
        assertEquals(1, access.list().size)
        assertThrows(GlNotFoundException::class.java) { runBlocking { access.revoke(bob, ErpRole.TREASURER) } }
        access.revoke(bob, ErpRole.FINANCE_CONTROLLER); assertTrue(access.list().isEmpty())
        assertEquals(setOf("ERP_ROLE_GRANTED", "ERP_ROLE_REVOKED"), audit.events.map { it.action }.toSet())
    }

    @Test fun `la matriz de permisos no da cierre ni administracion a roles operativos`() {
        ErpRole.entries.filter { it != ErpRole.FINANCE_CONTROLLER }.forEach { assertFalse(ErpPermission.GL_CLOSE in it.permissions, it.name) }
        ErpRole.entries.forEach { assertFalse(ErpPermission.ACCESS_ADMIN in it.permissions, it.name) }
        assertTrue(ErpRole.ERP_AUDITOR.permissions.all { it.name.endsWith("_READ") })
    }
}
