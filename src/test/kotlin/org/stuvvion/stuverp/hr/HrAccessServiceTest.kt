package org.stuvvion.stuverp.hr

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HrAccessServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)

    @Test
    fun `owner tiene todos los permisos y member ninguno por defecto`() = runTest {
        assertEquals(HrPermission.entries.toSet(), access.currentActor().permissions)
        principal.principal = AuthenticatedPrincipal(UUID.randomUUID(), tenant, "MEMBER")
        assertTrue(access.currentActor().permissions.isEmpty())
        assertThrows<HrForbiddenException> { access.require(HrPermission.ORG_READ) }
    }

    @Test
    fun `asignar y revocar rol queda auditado`() = runTest {
        val user = UUID.randomUUID()
        access.grant(user, HrRole.HR_ANALYST)
        assertThrows<HrConflictException> { access.grant(user, HrRole.HR_ANALYST) }
        principal.principal = AuthenticatedPrincipal(user, tenant, "MEMBER")
        assertEquals(setOf(HrPermission.ORG_READ, HrPermission.EMPLOYEE_READ, HrPermission.ATTENDANCE_READ, HrPermission.LEAVE_READ, HrPermission.RECRUITMENT_READ, HrPermission.DEVELOPMENT_READ), access.currentActor().permissions)
        assertThrows<HrForbiddenException> { access.grant(UUID.randomUUID(), HrRole.HR_ADMIN) }
        principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER")
        access.revoke(user, HrRole.HR_ANALYST)
        assertThrows<HrNotFoundException> { access.revoke(user, HrRole.HR_ANALYST) }
        assertEquals(listOf("HR_ROLE_GRANTED", "HR_ROLE_REVOKED"), audit.events.map { it.action })
    }

    @Test
    fun `rol en otro tenant no otorga permisos`() = runTest {
        val user = UUID.randomUUID()
        access.grant(user, HrRole.HR_ADMIN)
        principal.principal = AuthenticatedPrincipal(user, UUID.randomUUID(), "MEMBER")
        assertTrue(access.currentActor().permissions.isEmpty())
    }

    @Test
    fun `admin de RR HH no puede quitarse su propio rol`() = runTest {
        val admin = UUID.randomUUID()
        access.grant(admin, HrRole.HR_ADMIN)
        principal.principal = AuthenticatedPrincipal(admin, tenant, "MEMBER")
        assertThrows<HrConflictException> { access.revoke(admin, HrRole.HR_ADMIN) }
    }
}
