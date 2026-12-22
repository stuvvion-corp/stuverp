package org.stuvvion.stuverp.application.rest.finance

import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.request.finance.FixedAssetRegisterRequest
import org.stuvvion.stuverp.core.model.finance.FixedAsset
import org.stuvvion.stuverp.core.port.input.finance.GetFinancialReportUseCase
import org.stuvvion.stuverp.core.port.input.finance.ManageFixedAssetUseCase
import org.stuvvion.stuverp.core.saas.currentTenantId
import java.time.LocalDate
import java.util.UUID

@RestController
@RequestMapping("/api/v1/finance")
class FinanceController(
    private val assetUseCase: ManageFixedAssetUseCase,
    private val reportUseCase: GetFinancialReportUseCase
) {

    @PostMapping("/assets")
    @ResponseStatus(HttpStatus.CREATED)
    suspend fun registerAsset(
        @Valid @RequestBody request: FixedAssetRegisterRequest
    ): FixedAsset {
        val asset = FixedAsset(
            id                      = UUID.randomUUID(),
            tenantId                = currentTenantId(),
            name                    = request.name,
            purchaseDate            = LocalDate.now(),
            purchasePrice           = request.purchasePrice,
            usefulLifeMonths        = request.usefulLifeMonths,
            accumulatedDepreciation = java.math.BigDecimal.ZERO
        )
        return assetUseCase.registerAsset(asset)
    }

    @GetMapping("/assets")
    suspend fun listAssets(): ResponseEntity<List<FixedAsset>> =
        ResponseEntity.ok(assetUseCase.listAssets(currentTenantId()))

    /** Retirado: depreciaba en cada llamada (no idempotente) y sin asiento contable. La corrida real es POST /api/v1/fixed-assets/depreciation/{año}/{mes}. */
    @PostMapping("/assets/depreciate")
    suspend fun depreciate(): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(410).body(mapOf("error" to "Endpoint retirado: use POST /api/v1/fixed-assets/depreciation/{year}/{month}"))

    @GetMapping("/reports/balance-sheet")
    suspend fun getBalanceSheet(
        @RequestParam date: LocalDate
    ): ResponseEntity<Map<String, Any>> =
        ResponseEntity.ok(reportUseCase.generateBalanceSheet(date, currentTenantId()))

    @GetMapping("/reports/profit-and-loss")
    suspend fun getProfitAndLoss(
        @RequestParam from: LocalDate,
        @RequestParam to: LocalDate
    ): ResponseEntity<Map<String, Any>> =
        ResponseEntity.ok(reportUseCase.generateProfitAndLoss(from, to, currentTenantId()))
}