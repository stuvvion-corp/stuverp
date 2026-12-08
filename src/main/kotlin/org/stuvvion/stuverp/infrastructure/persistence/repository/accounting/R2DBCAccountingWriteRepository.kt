package org.stuvvion.stuverp.infrastructure.persistence.repository.accounting

import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.accounting.AccountingPatternEntity
import kotlinx.coroutines.reactor.awaitSingleOrNull
import java.util.UUID

@Repository
class R2DBCAccountingWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val writeDatabaseClient: DatabaseClient
) {
    suspend fun save(entity: AccountingPatternEntity): AccountingPatternEntity {
        val id = entity.id ?: UUID.randomUUID()
        writeDatabaseClient.sql(
            """
            INSERT INTO accounting_patterns(id, tenant_id, vendor_name, account_code, description, typical_accounts, frequency)
            VALUES (:id, :tenantId, :vendorName, :accountCode, :description, :typicalAccounts, :frequency)
            ON CONFLICT (id) DO UPDATE SET
                vendor_name = EXCLUDED.vendor_name,
                account_code = EXCLUDED.account_code,
                description = EXCLUDED.description,
                typical_accounts = EXCLUDED.typical_accounts,
                frequency = EXCLUDED.frequency
            """
        )
            .bind("id", id)
            .bind("tenantId", entity.tenantId)
            .bind("vendorName", entity.vendorName)
            .bind("accountCode", entity.accountCode)
            .run { if (entity.description == null) bindNull("description", String::class.java) else bind("description", entity.description) }
            .bind("typicalAccounts", entity.typicalAccounts)
            .bind("frequency", entity.frequency)
            .then()
            .awaitSingleOrNull()

        return entity.copy(id = id)
    }
}