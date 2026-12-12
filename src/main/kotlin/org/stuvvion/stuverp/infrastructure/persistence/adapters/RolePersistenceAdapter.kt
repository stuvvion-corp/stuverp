package org.stuvvion.stuverp.infrastructure.persistence.adapters

import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.auth.Permission
import org.stuvvion.stuverp.core.model.auth.Role
import org.stuvvion.stuverp.core.port.output.rbac.RoleRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.entity.rbac.PermissionEntity
import org.stuvvion.stuverp.infrastructure.persistence.entity.rbac.RoleEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.rbac.R2DBCPermissionReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.rbac.R2DBCRoleReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.rbac.R2DBCRoleWriteRepository
import java.util.UUID

@Component
class RolePersistenceAdapter(
    private val roleRead: R2DBCRoleReadRepository,
    private val roleWrite: R2DBCRoleWriteRepository,
    private val permRead: R2DBCPermissionReadRepository
) : RoleRepositoryPort {

    override suspend fun save(role: Role): Role {
        val entity = RoleEntity(
            id = role.id,
            tenantId = role.tenantId,
            name = role.name,
            description = role.description,
            isSystem = role.isSystem
        )
        val saved = roleWrite.save(entity)
        return toDomain(saved)
    }

    override suspend fun findById(id: UUID): Role? {
        return roleRead.findById(id)?.let { toDomain(it) }
    }

    override suspend fun findByNameInScope(name: String, tenantId: UUID): Role? {
        return roleRead.findByNameInScope(name, tenantId)?.let { toDomain(it) }
    }

    override suspend fun findAllForTenant(tenantId: UUID): List<Role> {
        return roleRead.findAllForTenant(tenantId).toList().map { toDomain(it) }
    }

    override suspend fun deactivate(id: UUID) {
        roleWrite.deactivate(id)
    }

    private suspend fun toDomain(entity: RoleEntity): Role {
        val permissions = permRead.findByRoleId(entity.id!!)
            .toList()
            .map { toPermissionDomain(it) }

        return Role(
            id = entity.id,
            tenantId = entity.tenantId,
            name = entity.name,
            description = entity.description,
            permissions = permissions,
            isSystem = entity.isSystem
        )
    }

    private fun toPermissionDomain(entity: PermissionEntity): Permission = Permission(
        id = entity.id!!,
        code = entity.code,
        module = entity.module,
        name = entity.name,
        description = entity.description,
        isSystem = entity.isSystem
    )
}

