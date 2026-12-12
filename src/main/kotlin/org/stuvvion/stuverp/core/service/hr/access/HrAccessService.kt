package org.stuvvion.stuverp.core.service.hr.access

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.port.output.hr.CurrentPrincipalPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrRoleGrantPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * RBAC de RR. HH. El OWNER de la organización en Management tiene todos los permisos; el resto, los de los roles
 * de RR. HH. asignados en este ERP. Fail-closed: sin rol, sin acceso.
 */
@Service
class HrAccessService(
    private val principals: CurrentPrincipalPort,
    private val grants: HrRoleGrantPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    suspend fun currentActor(): HrActor {
        val p = principals.current()
        val owner = p.managementRole.equals(OWNER_ROLE, ignoreCase = true)
        val roles = if (owner) emptySet() else grants.rolesOf(p.tenantId, p.userId)
        return HrActor(p.userId, p.tenantId, roles, owner)
    }

    suspend fun require(permission: HrPermission): HrActor {
        val actor = currentActor()
        if (!actor.can(permission)) throw HrForbiddenException("Permiso requerido: $permission")
        return actor
    }

    suspend fun listGrants(): List<HrRoleGrant> {
        val actor = require(HrPermission.ACCESS_ADMIN)
        return grants.list(actor.tenantId)
    }

    suspend fun grant(userId: UUID, role: HrRole): HrRoleGrant {
        val actor = require(HrPermission.ACCESS_ADMIN)
        val grant = HrRoleGrant(actor.tenantId, userId, role, actor.userId, now())
        uow.inTransaction {
            if (!grants.grant(grant)) throw HrConflictException("El usuario ya tiene el rol $role")
            audit.record(event(actor, "HR_ROLE_GRANTED", userId, null, mapOf("role" to role.name)))
        }
        return grant
    }

    suspend fun revoke(userId: UUID, role: HrRole) {
        val actor = require(HrPermission.ACCESS_ADMIN)
        if (userId == actor.userId && role == HrRole.HR_ADMIN && !actor.isOwner) {
            throw HrConflictException("No puede revocarse a sí mismo el rol HR_ADMIN")
        }
        uow.inTransaction {
            if (!grants.revoke(actor.tenantId, userId, role)) throw HrNotFoundException("El usuario no tiene el rol $role")
            audit.record(event(actor, "HR_ROLE_REVOKED", userId, mapOf("role" to role.name), null))
        }
    }

    companion object {
        const val OWNER_ROLE = "OWNER"
        const val ENTITY_USER_ACCESS = "USER_ACCESS"

        fun now(): Instant = Instant.now().truncatedTo(ChronoUnit.MICROS)

        fun event(actor: HrActor, action: String, entityId: UUID, before: Map<String, Any?>?, after: Map<String, Any?>?, entityType: String = ENTITY_USER_ACCESS) =
            HrAuditEvent(UUID.randomUUID(), actor.tenantId, actor.userId, action, entityType, entityId, before, after, now())
    }
}
