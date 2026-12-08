package org.stuvvion.stuverp.infrastructure.persistence.repository.provider

import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.core.model.provider.Provider
import kotlinx.coroutines.reactor.awaitSingleOrNull
import java.util.UUID

@Repository
class R2DBCProviderWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val writeDatabaseClient: DatabaseClient
) {
    suspend fun save(provider: Provider): Provider {
        writeDatabaseClient.sql(
            """
            INSERT INTO providers(id, name, contact_email, tax_id, payment_terms)
            VALUES (:id, :name, :contactEmail, :taxId, :paymentTerms)
            """
        )
            .bind("id", provider.id)
            .bind("name", provider.name)
            .bind("contactEmail", provider.contactEmail)
            .bind("taxId", provider.taxId)
            .bind("paymentTerms", provider.paymentTerms)
            .then()
            .awaitSingleOrNull()
        return provider
    }
}