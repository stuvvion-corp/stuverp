package org.stuvvion.stuverp.core.service.accounting

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.accounting.AccountingPattern
import org.stuvvion.stuverp.core.port.input.accounting.ManageAccountingUseCase
import org.stuvvion.stuverp.infrastructure.persistence.entity.accounting.AccountingPatternEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.accounting.R2DBCAccountingReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.accounting.R2DBCAccountingWriteRepository
import java.util.UUID

@Service
class AccountingService(
    private val writeRepository: R2DBCAccountingWriteRepository,
    private val readRepository: R2DBCAccountingReadRepository
) : ManageAccountingUseCase {

    private fun toDomain(entity: AccountingPatternEntity): AccountingPattern = AccountingPattern(
        id = entity.id,
        tenantId = entity.tenantId,
        vendorName = entity.vendorName,
        accountCode = entity.accountCode,
        description = entity.description,
        typicalAccounts = entity.typicalAccounts.split(",").filter { it.isNotBlank() },
        frequency = entity.frequency
    )

    private fun fromDomain(pattern: AccountingPattern): AccountingPatternEntity = AccountingPatternEntity(
        id = pattern.id,
        tenantId = pattern.tenantId,
        vendorName = pattern.vendorName,
        accountCode = pattern.accountCode,
        description = pattern.description,
        typicalAccounts = pattern.typicalAccounts.joinToString(","),
        frequency = pattern.frequency
    )

    override suspend fun createPattern(pattern: AccountingPattern): AccountingPattern {
        val saved = writeRepository.save(fromDomain(pattern))
        return toDomain(saved)
    }

    override suspend fun listPatterns(tenantId: UUID): List<AccountingPattern> {
        return readRepository.findAllByTenantId(tenantId).map { toDomain(it) }
    }

    override suspend fun getPattern(id: UUID, tenantId: UUID): AccountingPattern? {
        val entity = readRepository.findById(id) ?: return null
        return if (entity.tenantId == tenantId) toDomain(entity) else null
    }
}