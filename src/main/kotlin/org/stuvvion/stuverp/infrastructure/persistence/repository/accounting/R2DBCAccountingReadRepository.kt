package org.stuvvion.stuverp.infrastructure.persistence.repository.accounting

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.accounting.AccountingPatternEntity
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import java.util.UUID

@Repository
class R2DBCAccountingReadRepository(
    @Qualifier("readDatabaseClient")
    private val readDatabaseClient: DatabaseClient
) {
    private val mapper = { row: io.r2dbc.spi.Row, _: io.r2dbc.spi.RowMetadata? ->
        AccountingPatternEntity(
            id = row.get("id", UUID::class.java)!!,
            tenantId = row.get("tenant_id", UUID::class.java)!!,
            vendorName = row.get("vendor_name", String::class.java)!!,
            accountCode = row.get("account_code", String::class.java)!!,
            description = row.get("description", String::class.java),
            typicalAccounts = row.get("typical_accounts", String::class.java)!!,
            frequency = row.get("frequency", java.lang.Integer::class.java)!! as Int
        )
    }

    suspend fun findById(id: UUID): AccountingPatternEntity? {
        return readDatabaseClient.sql("SELECT * FROM accounting_patterns WHERE id = :id")
            .bind("id", id)
            .map(mapper)
            .one()
            .awaitSingleOrNull()
    }

    suspend fun findAllByTenantId(tenantId: UUID): List<AccountingPatternEntity> {
        return readDatabaseClient.sql("SELECT * FROM accounting_patterns WHERE tenant_id = :tenantId")
            .bind("tenantId", tenantId)
            .map(mapper)
            .all()
            .asFlow()
            .toList()
    }
}