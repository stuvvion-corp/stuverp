package org.stuvvion.stuverp.application.rest

import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.request.rbac.AssignPermissionRequest
import org.stuvvion.stuverp.application.dto.request.rbac.RoleCreateRequest
import org.stuvvion.stuverp.core.model.auth.Permission
import org.stuvvion.stuverp.core.model.auth.Role
import org.stuvvion.stuverp.core.port.input.rbac.ManageRoleUseCase
import org.stuvvion.stuverp.core.saas.currentTenantId
import java.util.UUID

@RestController
@RequestMapping("/api/v1/auth/roles")
@Validated
class RoleController(private val roleUseCase: ManageRoleUseCase) {

    @GetMapping
    suspend fun listRoles(): ResponseEntity<List<Role>> =
        ResponseEntity.ok(roleUseCase.listRoles(currentTenantId()))

    @GetMapping("/{id}")
    suspend fun getRole(@PathVariable id: UUID): ResponseEntity<Role> {
        val role = roleUseCase.getRole(id, currentTenantId()) ?: return ResponseEntity.notFound().build()
        return ResponseEntity.ok(role)
    }

    @PostMapping
    suspend fun createRole(@Valid @RequestBody request: RoleCreateRequest): ResponseEntity<Role> {
        val tenantId = currentTenantId()
        val role = Role(
            id = UUID.randomUUID(),
            tenantId = tenantId,
            name = request.name,
            description = request.description,
            permissions = emptyList(),
            isSystem = false
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(roleUseCase.createCustomRole(role))
    }

    @PutMapping("/{id}")
    suspend fun updateRole(
        @PathVariable id: UUID,
        @Valid @RequestBody request: RoleCreateRequest
    ): ResponseEntity<Role> {
        val tenantId = currentTenantId()
        val existing = roleUseCase.getRole(id, tenantId) ?: return ResponseEntity.notFound().build()
        val updated = existing.copy(name = request.name, description = request.description)
        return ResponseEntity.ok(roleUseCase.updateCustomRole(updated))
    }

    @DeleteMapping("/{id}")
    suspend fun deactivateRole(@PathVariable id: UUID): ResponseEntity<Void> {
        roleUseCase.deactivateCustomRole(id, currentTenantId())
        return ResponseEntity.noContent().build()
    }

    @GetMapping("/{id}/permissions")
    suspend fun listPermissionsForRole(@PathVariable id: UUID): ResponseEntity<List<Permission>> =
        ResponseEntity.ok(roleUseCase.listPermissionsForRole(id, currentTenantId()))

    @PostMapping("/{id}/permissions")
    suspend fun assignPermission(
        @PathVariable id: UUID,
        @RequestBody request: AssignPermissionRequest
    ): ResponseEntity<Void> {
        roleUseCase.assignPermissionToRole(id, request.permissionId, currentTenantId())
        return ResponseEntity.noContent().build()
    }

    @DeleteMapping("/{id}/permissions/{permissionId}")
    suspend fun removePermission(
        @PathVariable id: UUID,
        @PathVariable permissionId: UUID
    ): ResponseEntity<Void> {
        roleUseCase.removePermissionFromRole(id, permissionId, currentTenantId())
        return ResponseEntity.noContent().build()
    }

    @PostMapping("/{id}/users/{userId}")
    suspend fun assignRoleToUser(
        @PathVariable id: UUID,
        @PathVariable userId: UUID
    ): ResponseEntity<Void> {
        // TODO: replace with the authenticated user's id once available in TenantContext/security principal
        roleUseCase.assignRoleToUser(userId, id, currentTenantId(), assignedBy = null)
        return ResponseEntity.noContent().build()
    }

    @DeleteMapping("/{id}/users/{userId}")
    suspend fun removeRoleFromUser(
        @PathVariable id: UUID,
        @PathVariable userId: UUID
    ): ResponseEntity<Void> {
        roleUseCase.removeRoleFromUser(userId, id, currentTenantId())
        return ResponseEntity.noContent().build()
    }
}