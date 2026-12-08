package org.stuvvion.stuverp.core.port.output.rbac

import org.stuvvion.stuverp.core.model.auth.Role
import java.util.UUID

interface RoleRepositoryPort {
    suspend fun save(role: Role): Role
    suspend fun findById(id: UUID): Role?
    suspend fun findByNameInScope(name: String, tenantId: UUID): Role?
    suspend fun findAllForTenant(tenantId: UUID): List<Role>
    suspend fun deactivate(id: UUID)
}