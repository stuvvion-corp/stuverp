package org.stuvvion.stuverp.core.service.org

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlForbiddenException
import org.stuvvion.stuverp.core.model.gl.GlNotFoundException
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.org.Branch
import org.stuvvion.stuverp.core.model.org.LegalEntity
import org.stuvvion.stuverp.core.model.org.OrgRules
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.org.OrgRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import java.time.Instant
import java.util.UUID

data class EntityOption(val id: UUID, val code: String, val legalName: String)

/** Maestro de empresas legales y sucursales de un cliente. Base para separar contabilidad y documentos por entidad. */
@Service
class LegalEntityService(
    private val access: ErpAccessService,
    private val repo: OrgRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private suspend fun log(userId: UUID, tenantId: UUID, action: String, type: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), tenantId, userId, action, type, id, null, after, Instant.now()))

    suspend fun createEntity(code: String, legalName: String, taxId: String, countryCode: String, currency: String, parentId: UUID?): LegalEntity {
        val a = access.require(ErpPermission.ORG_WRITE)
        val country = OrgRules.country(countryCode)
        val e = LegalEntity(UUID.randomUUID(), a.tenantId, OrgRules.code(code), OrgRules.name(legalName, "razón social"), OrgRules.taxId(country, taxId), country, OrgRules.currency(currency), parentId, true)
        return uow.inTransaction {
            if (parentId != null) repo.entity(a.tenantId, parentId) ?: throw GlNotFoundException("Entidad matriz no existe")
            if (!repo.insertEntity(e)) throw GlConflictException("Ya existe una entidad con ese código o identificación tributaria")
            log(a.userId, a.tenantId, "ORG_ENTITY_CREATED", "LEGAL_ENTITY", e.id, mapOf("code" to e.code, "country" to e.countryCode, "parent" to parentId?.toString()))
            e
        }
    }

    suspend fun entities(): List<LegalEntity> = repo.entities(access.require(ErpPermission.ORG_READ).tenantId)

    /** Entidades activas para el selector de la app: cualquier rol ERP debe poder elegir en cuál trabaja. */
    suspend fun selectable(): List<EntityOption> {
        val a = access.currentActor()
        if (!a.isOwner && a.roles.isEmpty()) throw GlForbiddenException("Sin acceso al ERP")
        return repo.entities(a.tenantId).filter { it.active }.map { EntityOption(it.id, it.code, it.legalName) }
    }

    suspend fun setActive(id: UUID, active: Boolean): LegalEntity {
        val a = access.require(ErpPermission.ORG_WRITE)
        return uow.inTransaction {
            val e = repo.entity(a.tenantId, id) ?: throw GlNotFoundException("Entidad no existe")
            repo.setEntityActive(a.tenantId, id, active)
            log(a.userId, a.tenantId, if (active) "ORG_ENTITY_ACTIVATED" else "ORG_ENTITY_DEACTIVATED", "LEGAL_ENTITY", id, mapOf("active" to active))
            e.copy(active = active)
        }
    }

    suspend fun createBranch(legalEntityId: UUID, code: String, name: String): Branch {
        val a = access.require(ErpPermission.ORG_WRITE)
        val b = Branch(UUID.randomUUID(), a.tenantId, legalEntityId, OrgRules.code(code), OrgRules.name(name, "nombre"), true)
        return uow.inTransaction {
            val e = repo.entity(a.tenantId, legalEntityId) ?: throw GlNotFoundException("Entidad no existe")
            if (!e.active) throw GlConflictException("La entidad está inactiva")
            if (!repo.insertBranch(b)) throw GlConflictException("Ya existe la sucursal '${b.code}' en la entidad")
            log(a.userId, a.tenantId, "ORG_BRANCH_CREATED", "BRANCH", b.id, mapOf("entity" to legalEntityId.toString(), "code" to b.code))
            b
        }
    }

    suspend fun branches(legalEntityId: UUID): List<Branch> {
        val a = access.require(ErpPermission.ORG_READ)
        repo.entity(a.tenantId, legalEntityId) ?: throw GlNotFoundException("Entidad no existe")
        return repo.branches(a.tenantId, legalEntityId)
    }
}
