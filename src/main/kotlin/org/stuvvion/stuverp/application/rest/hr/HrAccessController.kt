package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.HrAccessResponse
import org.stuvvion.stuverp.application.dto.hr.RoleGrantRequest
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAuditQueryService
import java.time.Instant
import java.util.UUID

/** Roles de RR. HH., permisos efectivos del usuario y consulta de la bitácora de auditoría. */
@RestController
@RequestMapping("/api/v1/hr")
class HrAccessController(
    private val access: HrAccessService,
    private val auditQuery: HrAuditQueryService,
) {
    @GetMapping("/me/access")
    suspend fun myAccess(): HrAccessResponse = access.currentActor().let {
        HrAccessResponse(it.userId, it.tenantId, it.isOwner, it.roles, it.permissions)
    }

    @GetMapping("/access/grants")
    suspend fun grants() = access.listGrants()

    @PostMapping("/access/grants") @ResponseStatus(HttpStatus.CREATED)
    suspend fun grant(@RequestBody req: RoleGrantRequest) = access.grant(req.userId, req.role)

    @DeleteMapping("/access/grants/{userId}/{role}") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun revoke(@PathVariable userId: UUID, @PathVariable role: HrRole) = access.revoke(userId, role)

    @GetMapping("/audit")
    suspend fun audit(
        @RequestParam(required = false) entityType: String?,
        @RequestParam(required = false) entityId: UUID?,
        @RequestParam(required = false) from: Instant?,
        @RequestParam(required = false) to: Instant?,
        @RequestParam(defaultValue = "100") limit: Int,
    ) = auditQuery.find(entityType, entityId, from, to, limit)
}
