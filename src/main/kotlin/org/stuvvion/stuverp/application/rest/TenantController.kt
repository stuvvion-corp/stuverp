package org.stuvvion.stuverp.application.rest

import kotlinx.coroutines.reactor.awaitSingle
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.request.tenant.TenantProvisionRequest
import org.stuvvion.stuverp.application.dto.response.tenant.TenantProvisionResponse
import org.stuvvion.stuverp.core.service.tenant.TenantProvisioningService
import java.util.UUID

@RestController
@RequestMapping("/api/v1/tenants")
class TenantController(
    private val tenantProvisioningService: TenantProvisioningService
) {

    @PostMapping("/provision")
    suspend fun provisionTenant(@RequestBody request: TenantProvisionRequest): ResponseEntity<TenantProvisionResponse> {
        val tenantId = tenantProvisioningService.provisionTenant(request.name).awaitSingle()
        return ResponseEntity.status(HttpStatus.CREATED).body(
            TenantProvisionResponse(
                tenantId = tenantId,
                message = "Tenant '${request.name}' provisioned successfully"
            )
        )
    }
}
