package org.stuvvion.stuverp.core.service.erp

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.*
import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlForbiddenException
import org.stuvvion.stuverp.core.model.gl.GlNotFoundException
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.port.output.erp.ErpRoleGrantPort
import org.stuvvion.stuverp.core.port.output.hr.CurrentPrincipalPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import java.time.Instant
import java.util.UUID

/**
 * Autorización de contabilidad, bancos e inventario. Fail-closed: sin rol, sin acceso. El OWNER de la organización en
 * Management tiene todos los permisos y es el único que administra accesos. Un usuario no puede asignarse roles a sí mismo.
 */
@Service
class ErpAccessService(
    private val principals: CurrentPrincipalPort,
    private val grants: ErpRoleGrantPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    suspend fun currentActor(): ErpActor {
        val p = principals.current()
        val owner = p.managementRole.equals("OWNER", ignoreCase = true)
        return ErpActor(p.userId, p.tenantId, if (owner) emptySet() else grants.rolesOf(p.tenantId, p.userId), owner)
    }

    /** Permisos efectivos de la persona autenticada (el OWNER tiene todos). Solo orienta a la interfaz: cada operación vuelve a validarse. */
    suspend fun myAccess(): MyErpAccess {
        val a = currentActor()
        val perms = if (a.isOwner) ErpPermission.entries.toSet() else a.roles.flatMap { it.permissions }.toSet()
        return MyErpAccess(a.userId, a.tenantId, a.isOwner, a.roles.map { it.name }.sorted(), perms.map { it.name }.sorted())
    }

    suspend fun require(permission: ErpPermission): ErpActor {
        val a = currentActor()
        if (!a.can(permission)) throw GlForbiddenException("Permiso requerido: $permission")
        return a
    }

    suspend fun list(): List<ErpRoleGrant> = grants.list(require(ErpPermission.ACCESS_ADMIN).tenantId)

    suspend fun grant(userId: UUID, role: ErpRole): ErpRoleGrant {
        val a = require(ErpPermission.ACCESS_ADMIN)
        if (userId == a.userId && !a.isOwner) throw GlForbiddenException("No puede asignarse roles a sí mismo")
        val g = ErpRoleGrant(a.tenantId, userId, role, a.userId, Instant.now())
        return uow.inTransaction {
            if (!grants.grant(g)) throw GlConflictException("El usuario ya tiene el rol $role")
            audit.record(HrAuditEvent(UUID.randomUUID(), a.tenantId, a.userId, "ERP_ROLE_GRANTED", "ERP_ACCESS", userId, null, mapOf("role" to role.name), Instant.now()))
            g
        }
    }

    suspend fun revoke(userId: UUID, role: ErpRole) {
        val a = require(ErpPermission.ACCESS_ADMIN)
        uow.inTransaction {
            if (!grants.revoke(a.tenantId, userId, role)) throw GlNotFoundException("El usuario no tiene el rol $role")
            audit.record(HrAuditEvent(UUID.randomUUID(), a.tenantId, a.userId, "ERP_ROLE_REVOKED", "ERP_ACCESS", userId, mapOf("role" to role.name), null, Instant.now()))
        }
    }
}

data class MyErpAccess(val userId: java.util.UUID, val tenantId: java.util.UUID, val owner: Boolean, val roles: List<String>, val permissions: List<String>)
