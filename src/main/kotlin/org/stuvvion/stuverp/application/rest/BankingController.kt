package org.stuvvion.stuverp.application.rest

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.model.banking.BankAccount
import org.stuvvion.stuverp.core.model.banking.BankTransaction
import org.stuvvion.stuverp.core.port.input.banking.ManageBankAccountUseCase
import org.stuvvion.stuverp.core.port.input.banking.ReconcileBankUseCase
import org.stuvvion.stuverp.core.saas.TenantContextHolder
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.stuvvion.stuverp.application.dto.request.banking.ReconcileConfirmRequest
import reactor.core.publisher.Mono
import java.util.*

@RestController
@RequestMapping("/api/v1/banking")
class BankingController(
    private val manageBankUseCase: ManageBankAccountUseCase,
    private val reconcileUseCase: ReconcileBankUseCase
) {

    @PostMapping("/accounts")
    suspend fun createAccount(
        @RequestBody account: BankAccount
    ): ResponseEntity<BankAccount> =
        ResponseEntity
            .status(HttpStatus.CREATED)
            .body(manageBankUseCase.createAccount(account))

    @GetMapping("/accounts")
    suspend fun listAccounts(): ResponseEntity<List<BankAccount>> {
        val tenantId = resolveTenantId()
        return ResponseEntity.ok(manageBankUseCase.listAccounts(tenantId))
    }

    @PostMapping("/reconciliation/confirm")
    suspend fun confirmReconciliation(
        @RequestBody request: ReconcileConfirmRequest
    ): ResponseEntity<Map<String, Any>> {
        val success = reconcileUseCase.reconcile(
            accountId = request.accountId,
            transactionId = request.transactionId
        )
        return if (success) {
            ResponseEntity.ok(mapOf("status" to "success"))
        } else {
            ResponseEntity.internalServerError().body(mapOf("status" to "error"))
        }
    }

    @GetMapping("/accounts/{accountId}/transactions")
    suspend fun getTransactions(
        @PathVariable accountId: UUID
    ): ResponseEntity<List<BankTransaction>> {
        val tenantId = resolveTenantId()
        val transactions = reconcileUseCase.getTransactions(accountId, tenantId)
        return ResponseEntity.ok(transactions)
    }

    private suspend fun resolveTenantId(): UUID =
        Mono.deferContextual { ctx ->
            val id = TenantContextHolder.getTenantId(ctx)
            if (id != null) Mono.just(id)
            else Mono.error(IllegalStateException("Tenant ID not found — check TenantResolverFilter"))
        }.awaitSingleOrNull()
            ?: throw IllegalStateException("Tenant ID resolved as null")
}