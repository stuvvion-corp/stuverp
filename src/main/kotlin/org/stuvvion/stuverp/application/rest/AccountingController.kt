package org.stuvvion.stuverp.application.rest

import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.request.accounting.AccountingPatternCreateRequest
import org.stuvvion.stuverp.application.dto.request.finance.BudgetCreateRequest
import org.stuvvion.stuverp.core.model.accounting.AccountingPattern
import org.stuvvion.stuverp.core.model.accounting.Budget
import org.stuvvion.stuverp.core.port.input.accounting.ManageAccountingUseCase
import org.stuvvion.stuverp.core.port.input.accounting.ManageBudgetUseCase
import org.stuvvion.stuverp.core.saas.currentTenantId
import java.util.UUID

@RestController
@RequestMapping("/api/v1/accounting")
@Validated
class AccountingController(
    private val manageAccountingUseCase: ManageAccountingUseCase,
    private val budgetUseCase: ManageBudgetUseCase
) {

    @PostMapping("/patterns")
    suspend fun createPattern(
        @Valid @RequestBody request: AccountingPatternCreateRequest
    ): ResponseEntity<AccountingPattern> {
        val pattern = AccountingPattern(
            tenantId        = currentTenantId(),
            vendorName      = request.vendorName,
            accountCode     = request.accountCode,
            description     = request.description,
            typicalAccounts = request.typicalAccounts,
            frequency       = 1
        )
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(manageAccountingUseCase.createPattern(pattern))
    }

    @GetMapping("/patterns")
    suspend fun listPatterns(): ResponseEntity<List<AccountingPattern>> =
        ResponseEntity.ok(manageAccountingUseCase.listPatterns(currentTenantId()))

    @GetMapping("/patterns/{id}")
    suspend fun getPattern(@PathVariable id: UUID): ResponseEntity<AccountingPattern> =
        manageAccountingUseCase.getPattern(id, currentTenantId())
            ?.let { ResponseEntity.ok(it) }
            ?: ResponseEntity.notFound().build()

    @PostMapping("/budgets")
    suspend fun createBudget(
        @Valid @RequestBody request: BudgetCreateRequest
    ): ResponseEntity<Budget> {
        val budget = Budget(
            tenantId      = currentTenantId(),
            costCenterId  = request.costCenterId,
            accountId     = request.accountId,
            period        = request.period,
            plannedAmount = request.plannedAmount,
            type          = request.type
        )
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(budgetUseCase.createBudget(budget))
    }

    @GetMapping("/budgets")
    suspend fun listBudgets(
        @RequestParam period: String
    ): ResponseEntity<List<Budget>> =
        ResponseEntity.ok(budgetUseCase.getBudgetsByPeriod(currentTenantId(), period))
}