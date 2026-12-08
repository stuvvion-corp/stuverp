package org.stuvvion.stuverp.infrastructure.persistence.repository.company

import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.company.CompanyEntity
import kotlinx.coroutines.reactor.awaitSingleOrNull
import java.util.UUID

@Repository
class R2DBCCompanyWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val writeDatabaseClient: DatabaseClient
) {
    suspend fun save(entity: CompanyEntity): CompanyEntity {
        return if (entity.id == null) {
            val generatedId = UUID.randomUUID()
            writeDatabaseClient.sql(
                """
                INSERT INTO companies(id, legal_name, tax_id, address, is_active)
                VALUES (:id, :legalName, :taxId, :address, :isActive)
                """
            )
                .bind("id", generatedId)
                .bind("legalName", entity.legalName)
                .bind("taxId", entity.taxId)
                .run { if (entity.address == null) bindNull("address", String::class.java) else bind("address", entity.address) }
                .bind("isActive", entity.isActive)
                .then()
                .awaitSingleOrNull()

            entity.copy(id = generatedId)
        } else {
            writeDatabaseClient.sql(
                """
                UPDATE companies 
                SET legal_name = :legalName, tax_id = :taxId, address = :address, is_active = :isActive
                WHERE id = :id
                """
            )
                .bind("id", entity.id)
                .bind("legalName", entity.legalName)
                .bind("taxId", entity.taxId)
                .run { if (entity.address == null) bindNull("address", String::class.java) else bind("address", entity.address) }
                .bind("isActive", entity.isActive)
                .then()
                .awaitSingleOrNull()

            entity
        }
    }
}
