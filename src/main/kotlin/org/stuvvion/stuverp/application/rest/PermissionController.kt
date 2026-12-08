package org.stuvvion.stuverp.application.rest

import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.request.rbac.CreatePermissionRequest
import org.stuvvion.stuverp.application.dto.request.rbac.UpdatePermissionRequest
import org.stuvvion.stuverp.core.model.auth.Permission
import org.stuvvion.stuverp.core.port.input.rbac.ManageRoleUseCase
import java.util.UUID

@RestController
@RequestMapping("/api/v1/auth/permissions")
@Validated
class PermissionController(private val roleUseCase: ManageRoleUseCase) {

    @GetMapping
    suspend fun listPermissions(): ResponseEntity<List<Permission>> =
        ResponseEntity.ok(roleUseCase.listPermissions())

    @GetMapping("/module/{module}")
    suspend fun listByModule(@PathVariable module: String): ResponseEntity<List<Permission>> =
        ResponseEntity.ok(roleUseCase.listPermissionsByModule(module))

    @GetMapping("/{id}")
    suspend fun getPermission(@PathVariable id: UUID): ResponseEntity<Permission> {
        val permission = roleUseCase.getPermissionById(id) ?: return ResponseEntity.notFound().build()
        return ResponseEntity.ok(permission)
    }

    @PostMapping
    suspend fun createPermission(@Valid @RequestBody request: CreatePermissionRequest): ResponseEntity<Permission> =
        ResponseEntity.status(HttpStatus.CREATED).body(
            roleUseCase.createPermission(request.code, request.name, request.module, request.description)
        )

    @PutMapping("/{id}")
    suspend fun updatePermission(
        @PathVariable id: UUID,
        @Valid @RequestBody request: UpdatePermissionRequest
    ): ResponseEntity<Permission> =
        ResponseEntity.ok(
            roleUseCase.updatePermission(id, request.code, request.name, request.module, request.description)
        )

    @DeleteMapping("/{id}")
    suspend fun deactivatePermission(@PathVariable id: UUID): ResponseEntity<Void> {
        roleUseCase.deactivatePermission(id)
        return ResponseEntity.noContent().build()
    }
}