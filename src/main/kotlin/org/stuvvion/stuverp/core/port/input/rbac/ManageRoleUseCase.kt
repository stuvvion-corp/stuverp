package org.stuvvion.stuverp.core.port.input.rbac

import org.stuvvion.stuverp.core.model.auth.Permission
import org.stuvvion.stuverp.core.model.auth.Role
import java.util.UUID

interface ManageRoleUseCase {

    // ---- System roles (global catalog, no tenant — typically admin-only) ----
    suspend fun createSystemRole(name: String, description: String?): Role
    suspend fun updateSystemRole(id: UUID, name: String, description: String?): Role
    suspend fun deactivateSystemRole(id: UUID)

    // ---- Tenant custom roles ----
    suspend fun createCustomRole(role: Role): Role
    suspend fun updateCustomRole(role: Role): Role
    suspend fun deactivateCustomRole(id: UUID, tenantId: UUID)

    // ---- Role lookup (scoped: system roles + the tenant's own custom roles) ----
    suspend fun getRole(id: UUID, tenantId: UUID): Role?
    suspend fun listRoles(tenantId: UUID): List<Role>

    // ---- Permission catalog (global, not tenant-owned) ----
    suspend fun createPermission(code: String, name: String, module: String, description: String?): Permission
    suspend fun updatePermission(id: UUID, code: String, name: String, module: String, description: String?): Permission
    suspend fun deactivatePermission(id: UUID)
    suspend fun listPermissions(): List<Permission>
    suspend fun listPermissionsByModule(module: String): List<Permission>
    suspend fun getPermissionById(id: UUID): Permission?

    // ---- Role <-> Permission assignment (tenant-scoped for custom roles) ----
    suspend fun assignPermissionToRole(roleId: UUID, permissionId: UUID, tenantId: UUID)
    suspend fun removePermissionFromRole(roleId: UUID, permissionId: UUID, tenantId: UUID)
    suspend fun listPermissionsForRole(roleId: UUID, tenantId: UUID): List<Permission>

    // ---- User <-> Role assignment (tenant-scoped) ----
    suspend fun assignRoleToUser(userId: UUID, roleId: UUID, tenantId: UUID, assignedBy: UUID?)
    suspend fun removeRoleFromUser(userId: UUID, roleId: UUID, tenantId: UUID)
    suspend fun listRolesForUser(userId: UUID, tenantId: UUID): List<Role>
    suspend fun listUsersForRole(roleId: UUID, tenantId: UUID): List<UUID>
}