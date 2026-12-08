package org.stuvvion.stuverp.infrastructure.persistence.adapters

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.enums.type.BudgetType
import org.stuvvion.stuverp.core.model.accounting.Budget
import org.stuvvion.stuverp.core.model.accounting.LedgerEntry
import org.stuvvion.stuverp.core.port.output.accounting.BudgetRepositoryPort
import org.stuvvion.stuverp.core.port.output.accounting.LedgerRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.entity.accounting.BudgetEntity
import org.stuvvion.stuverp.infrastructure.persistence.entity.accounting.LedgerEntryEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.accounting.R2DBCBudgetReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.accounting.R2DBCBudgetWriteRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.accounting.R2DBCLedgerReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.accounting.R2DBCLedgerWriteRepository
import java.util.*

@Component
class AccountingPersistenceAdapter(
    private val ledgerRead: R2DBCLedgerReadRepository,
    private val ledgerWrite: R2DBCLedgerWriteRepository,
    private val budgetRead: R2DBCBudgetReadRepository,
    private val budgetWrite: R2DBCBudgetWriteRepository
) : LedgerRepositoryPort, BudgetRepositoryPort {

    override suspend fun save(entry: LedgerEntry): LedgerEntry {
        val entity = LedgerEntryEntity(
            id = entry.id,
            tenantId = entry.tenantId,
            journalId = entry.journalId,
            accountId = entry.accountId,
            costCenterId = entry.costCenterId,
            debit = entry.debit,
            credit = entry.credit,
            description = entry.description,
            reference = entry.reference
        )
        val saved = ledgerWrite.save(entity)
        return LedgerEntry(
            id = saved.id,
            tenantId = saved.tenantId,
            journalId = saved.journalId,
            accountId = saved.accountId,
            costCenterId = saved.costCenterId,
            debit = saved.debit,
            credit = saved.credit,
            description = saved.description,
            reference = saved.reference,
            timestamp = saved.createdAt
        )
    }

    override suspend fun findAll(tenantId: UUID): List<LedgerEntry> {
        return ledgerRead.findAllByTenantId(tenantId).map {
            LedgerEntry(
                id = it.id,
                tenantId = it.tenantId,
                journalId = it.journalId,
                accountId = it.accountId,
                costCenterId = it.costCenterId,
                debit = it.debit,
                credit = it.credit,
                description = it.description,
                reference = it.reference,
                timestamp = it.createdAt
            )
        }
    }

    override suspend fun save(budget: Budget): Budget {
        val entity = BudgetEntity(
            id = budget.id,
            tenantId = budget.tenantId,
            costCenterId = budget.costCenterId,
            accountId = budget.accountId,
            period = budget.period,
            plannedAmount = budget.plannedAmount,
            actualAmount = budget.actualAmount,
            type = budget.type.name
        )
        val saved = budgetWrite.save(entity)
        return Budget(
            id = saved.id,
            tenantId = saved.tenantId,
            costCenterId = saved.costCenterId,
            accountId = saved.accountId,
            period = saved.period,
            plannedAmount = saved.plannedAmount,
            actualAmount = saved.actualAmount,
            type = BudgetType.valueOf(saved.type)
        )
    }

    override suspend fun findByPeriod(tenantId: UUID, period: String): List<Budget> {
        return budgetRead.findAllByTenantIdAndPeriod(tenantId, period).map {
            Budget(
                id = it.id,
                tenantId = it.tenantId,
                costCenterId = it.costCenterId,
                accountId = it.accountId,
                period = it.period,
                plannedAmount = it.plannedAmount,
                actualAmount = it.actualAmount,
                type = BudgetType.valueOf(it.type)
            )
        }
    }
}