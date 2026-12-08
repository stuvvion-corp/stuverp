package org.stuvvion.stuverp.core.port.output.rbac

import org.stuvvion.stuverp.core.model.auth.Permission

interface PermissionRepositoryPort {
    suspend fun save(permission: Permission): Permission
    suspend fun findAll(): List<Permission>
    suspend fun findByModule(module: String): List<Permission>
}
