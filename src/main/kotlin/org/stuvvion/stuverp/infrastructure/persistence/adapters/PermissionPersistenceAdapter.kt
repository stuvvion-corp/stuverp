package org.stuvvion.stuverp.infrastructure.persistence.adapters

import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.auth.Permission
import org.stuvvion.stuverp.core.port.output.rbac.PermissionRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.entity.rbac.PermissionEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.rbac.R2DBCPermissionReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.rbac.R2DBCPermissionWriteRepository

@Component
class PermissionPersistenceAdapter(
    private val permRead: R2DBCPermissionReadRepository,
    private val permWrite: R2DBCPermissionWriteRepository
) : PermissionRepositoryPort {

    override suspend fun save(permission: Permission): Permission {
        val entity = PermissionEntity(
            id = permission.id,
            code = permission.code,
            name = permission.name,
            module = permission.module,
            description = permission.description
        )
        val saved = permWrite.save(entity)
        return toDomain(saved)
    }

    override suspend fun findAll(): List<Permission> {
        return permRead.findAll().toList().map { toDomain(it) }
    }

    override suspend fun findByModule(module: String): List<Permission> {
        return permRead.findByModule(module).toList().map { toDomain(it) }
    }

    private fun toDomain(entity: PermissionEntity): Permission = Permission(
        id = entity.id!!,
        code = entity.code,
        module = entity.module,
        name = entity.name,
        description = entity.description,
        isSystem = entity.isSystem
    )
}