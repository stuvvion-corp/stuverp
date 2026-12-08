package org.stuvvion.stuverp.core.service.rbac

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.auth.Permission
import org.stuvvion.stuverp.core.model.auth.Role
import org.stuvvion.stuverp.core.port.input.rbac.ManageRoleUseCase
import org.stuvvion.stuverp.infrastructure.persistence.entity.rbac.PermissionEntity
import org.stuvvion.stuverp.infrastructure.persistence.entity.rbac.RoleEntity
import org.stuvvion.stuverp.infrastructure.persistence.entity.rbac.RolePermissionEntity
import org.stuvvion.stuverp.infrastructure.persistence.entity.user.UserRoleEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.rbac.*
import org.stuvvion.stuverp.infrastructure.persistence.repository.user.R2DBCUserRoleReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.user.R2DBCUserRoleWriteRepository
import java.time.Instant
import java.util.UUID

@Service
class RbacService(
    private val roleReadRepo: R2DBCRoleReadRepository,
    private val roleWriteRepo: R2DBCRoleWriteRepository,
    private val permReadRepo: R2DBCPermissionReadRepository,
    private val permWriteRepo: R2DBCPermissionWriteRepository,
    private val rolePermWriteRepo: R2DBCRolePermissionWriteRepository,
    private val userRoleReadRepo: R2DBCUserRoleReadRepository,
    private val userRoleWriteRepo: R2DBCUserRoleWriteRepository
) : ManageRoleUseCase {

    // ---- System roles ----

    override suspend fun createSystemRole(name: String, description: String?): Role {
        val entity = RoleEntity(
            tenantId = null,
            name = name,
            description = description,
            isSystem = true
        )
        return roleWriteRepo.save(entity).toDomain()
    }

    override suspend fun updateSystemRole(id: UUID, name: String, description: String?): Role {
        val existing = roleReadRepo.findById(id)
            ?: throw NoSuchElementException("Role $id not found")
        require(existing.isSystem) { "Role $id is not a system role" }

        val updated = existing.copy(name = name, description = description)
        return roleWriteRepo.save(updated).toDomain()
    }

    override suspend fun deactivateSystemRole(id: UUID) {
        val existing = roleReadRepo.findById(id)
            ?: throw NoSuchElementException("Role $id not found")
        require(existing.isSystem) { "Role $id is not a system role" }
        roleWriteRepo.deactivate(id)
    }

    // ---- Tenant custom roles ----

    override suspend fun createCustomRole(role: Role): Role {
        require(!role.isSystem) { "System roles cannot be created through this endpoint" }
        val tenantId = requireNotNull(role.tenantId) { "A custom role must belong to a tenant" }

        val existing = roleReadRepo.findByNameInScope(role.name, tenantId)
        require(existing == null) { "A role named '${role.name}' already exists for this tenant" }

        val entity = RoleEntity(
            tenantId = tenantId,
            name = role.name,
            description = role.description,
            isSystem = false
        )
        return roleWriteRepo.save(entity).toDomain()
    }

    override suspend fun updateCustomRole(role: Role): Role {
        require(!role.isSystem) { "System roles cannot be modified through this endpoint" }
        val tenantId = requireNotNull(role.tenantId) { "A custom role must belong to a tenant" }

        val existing = roleReadRepo.findById(role.id)
            ?: throw NoSuchElementException("Role ${role.id} not found")
        require(!existing.isSystem) { "Role ${role.id} is a system role and cannot be modified here" }
        require(existing.tenantId == tenantId) { "Role ${role.id} does not belong to this tenant" }

        val updated = existing.copy(name = role.name, description = role.description)
        return roleWriteRepo.save(updated).toDomain()
    }

    override suspend fun deactivateCustomRole(id: UUID, tenantId: UUID) {
        val existing = roleReadRepo.findById(id)
            ?: throw NoSuchElementException("Role $id not found")
        require(!existing.isSystem) { "System roles cannot be deactivated through this endpoint" }
        require(existing.tenantId == tenantId) { "Role $id does not belong to this tenant" }
        roleWriteRepo.deactivate(id)
    }

    // ---- Role lookup ----

    override suspend fun getRole(id: UUID, tenantId: UUID): Role? {
        val entity = roleReadRepo.findById(id) ?: return null
        if (!isVisibleToTenant(entity, tenantId)) return null

        val permissions = permReadRepo.findByRoleId(id).map { it.toDomain() }.toList()
        return entity.toDomain(permissions)
    }

    override suspend fun listRoles(tenantId: UUID): List<Role> =
        roleReadRepo.findAllForTenant(tenantId).map { entity ->
            val permissions = permReadRepo.findByRoleId(entity.id!!).map { it.toDomain() }.toList()
            entity.toDomain(permissions)
        }.toList()

    // ---- Permissions (global catalog) ----

    override suspend fun createPermission(code: String, name: String, module: String, description: String?): Permission =
        permWriteRepo.save(PermissionEntity(code = code, name = name, module = module, description = description)).toDomain()

    override suspend fun updatePermission(id: UUID, code: String, name: String, module: String, description: String?): Permission {
        val existing = permReadRepo.findById(id)
            ?: throw NoSuchElementException("Permission $id not found")
        require(!existing.isSystem) { "Cannot modify system permission" }
        return permWriteRepo.save(existing.copy(code = code, name = name, module = module, description = description)).toDomain()
    }

    override suspend fun deactivatePermission(id: UUID) {
        val existing = permReadRepo.findById(id)
            ?: throw NoSuchElementException("Permission $id not found")
        require(!existing.isSystem) { "Cannot deactivate system permission" }
        permWriteRepo.deactivate(id)
    }

    override suspend fun listPermissions(): List<Permission> =
        permReadRepo.findAll().map { it.toDomain() }.toList()

    override suspend fun listPermissionsByModule(module: String): List<Permission> =
        permReadRepo.findByModule(module).map { it.toDomain() }.toList()

    override suspend fun getPermissionById(id: UUID): Permission? =
        permReadRepo.findById(id)?.toDomain()

    // ---- Role <-> Permission assignment ----

    override suspend fun assignPermissionToRole(roleId: UUID, permissionId: UUID, tenantId: UUID) {
        val role = roleReadRepo.findById(roleId)
            ?: throw NoSuchElementException("Role $roleId not found")
        require(role.tenantId == tenantId) {
            "Only custom roles owned by this tenant can have permissions modified through this endpoint"
        }
        permReadRepo.findById(permissionId)
            ?: throw NoSuchElementException("Permission $permissionId not found")

        rolePermWriteRepo.save(RolePermissionEntity(roleId = roleId, permissionId = permissionId))
    }

    override suspend fun removePermissionFromRole(roleId: UUID, permissionId: UUID, tenantId: UUID) {
        val role = roleReadRepo.findById(roleId)
            ?: throw NoSuchElementException("Role $roleId not found")
        require(role.tenantId == tenantId) {
            "Only custom roles owned by this tenant can have permissions modified through this endpoint"
        }
        rolePermWriteRepo.delete(roleId, permissionId)
    }

    override suspend fun listPermissionsForRole(roleId: UUID, tenantId: UUID): List<Permission> {
        val role = roleReadRepo.findById(roleId)
            ?: throw NoSuchElementException("Role $roleId not found")
        require(isVisibleToTenant(role, tenantId)) { "Role $roleId is not visible to this tenant" }

        return permReadRepo.findByRoleId(roleId).map { it.toDomain() }.toList()
    }

    // ---- User <-> Role assignment ----

    override suspend fun assignRoleToUser(userId: UUID, roleId: UUID, tenantId: UUID, assignedBy: UUID?) {
        val role = roleReadRepo.findById(roleId)
            ?: throw NoSuchElementException("Role $roleId not found")
        require(isVisibleToTenant(role, tenantId)) {
            "Role $roleId is not visible to this tenant and cannot be assigned"
        }
        userRoleWriteRepo.save(
            UserRoleEntity(
                userId = userId,
                roleId = roleId,
                assignedAt = Instant.now(),
                assignedBy = assignedBy?.toString()
            )
        )
    }

    override suspend fun removeRoleFromUser(userId: UUID, roleId: UUID, tenantId: UUID) {
        val role = roleReadRepo.findById(roleId)
            ?: throw NoSuchElementException("Role $roleId not found")
        require(isVisibleToTenant(role, tenantId)) {
            "Role $roleId is not visible to this tenant"
        }
        userRoleWriteRepo.delete(userId, roleId)
    }

    override suspend fun listRolesForUser(userId: UUID, tenantId: UUID): List<Role> =
        roleReadRepo.findByUserId(userId)
            .toList()
            .filter { isVisibleToTenant(it, tenantId) }
            .map { entity ->
                val permissions = permReadRepo.findByRoleId(entity.id!!).map { it.toDomain() }.toList()
                entity.toDomain(permissions)
            }

    override suspend fun listUsersForRole(roleId: UUID, tenantId: UUID): List<UUID> {
        val role = roleReadRepo.findById(roleId)
            ?: throw NoSuchElementException("Role $roleId not found")
        require(isVisibleToTenant(role, tenantId)) { "Role $roleId is not visible to this tenant" }

        return userRoleReadRepo.findByRoleIdAndUserTenantId(roleId, tenantId).toList().map { it.userId }
    }

    // ---- Helpers ----

    private fun isVisibleToTenant(role: RoleEntity, tenantId: UUID): Boolean =
        role.tenantId == null || role.tenantId == tenantId

    private fun RoleEntity.toDomain(permissions: List<Permission> = emptyList()) = Role(
        id = id ?: throw IllegalStateException("Persisted role must have an id"),
        tenantId = tenantId,
        name = name,
        description = description,
        permissions = permissions,
        isSystem = isSystem
    )

    private fun PermissionEntity.toDomain() = Permission(
        id = id ?: throw IllegalStateException("Persisted permission must have an id"),
        code = code,
        name = name,
        module = module,
        description = description,
        isSystem = isSystem
    )
}