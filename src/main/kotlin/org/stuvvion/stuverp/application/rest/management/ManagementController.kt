package org.stuvvion.stuverp.application.rest.management

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.request.management.BulkImportRequest
import org.stuvvion.stuverp.core.port.input.management.GetAICoachUseCase
import org.stuvvion.stuverp.core.port.input.management.GetBusinessKPIUseCase
import org.stuvvion.stuverp.core.port.input.management.ProcessBulkImportUseCase
import org.stuvvion.stuverp.core.saas.currentTenantId
import jakarta.validation.Valid

@RestController
@RequestMapping("/api/v1/management")
class ManagementController(
    private val kpiUseCase: GetBusinessKPIUseCase,
    private val aiUseCase: GetAICoachUseCase,
    private val importUseCase: ProcessBulkImportUseCase
) {

    @GetMapping("/analytics/dashboard")
    suspend fun getDashboard(): ResponseEntity<Map<String, Any>> {
        return ResponseEntity.ok(kpiUseCase.getGlobalDashboard(currentTenantId()))
    }

    @GetMapping("/analytics/ai/summary")
    suspend fun getAiSummary(): ResponseEntity<String> {
        return ResponseEntity.ok(aiUseCase.generateDailySummary(currentTenantId()))
    }

    @PostMapping("/import")
    suspend fun importData(
        @Valid @RequestBody request: BulkImportRequest
    ): ResponseEntity<Map<String, Any>> {
        val result = importUseCase.importCsv(request.type, request.csvContent, currentTenantId())
        return ResponseEntity.ok(result)
    }
}