package org.stuvvion.stuverp.infrastructure.persistence.repository.company

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.company.CompanyEntity
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.reactive.asFlow
import java.util.UUID

@Repository
class R2DBCCompanyReadRepository(
    @Qualifier("readDatabaseClient")
    private val readDatabaseClient: DatabaseClient
) {
    private val mapper = { row: io.r2dbc.spi.Row, _: io.r2dbc.spi.RowMetadata? ->
        CompanyEntity(
            id = row.get("id", UUID::class.java)!!,
            legalName = row.get("legal_name", String::class.java)!!,
            taxId = row.get("tax_id", String::class.java)!!,
            address = row.get("address", String::class.java),
            isActive = row.get("is_active", java.lang.Boolean::class.java)!! as Boolean
        )
    }

    suspend fun findById(id: UUID): CompanyEntity? {
        return readDatabaseClient.sql("SELECT * FROM companies WHERE id = :id")
            .bind("id", id)
            .map(mapper)
            .one()
            .awaitSingleOrNull()
    }

    fun findAll(): Flow<CompanyEntity> {
        return readDatabaseClient.sql("SELECT * FROM companies")
            .map(mapper)
            .all()
            .asFlow()
    }
}
