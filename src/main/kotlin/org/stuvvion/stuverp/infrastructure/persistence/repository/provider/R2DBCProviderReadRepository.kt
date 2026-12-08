package org.stuvvion.stuverp.infrastructure.persistence.repository.provider

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.core.model.provider.Provider
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import java.util.UUID

@Repository
class R2DBCProviderReadRepository(
    @Qualifier("readDatabaseClient")
    private val readDatabaseClient: DatabaseClient
) {
    suspend fun findById(id: UUID): Provider? {
        return readDatabaseClient.sql(
            """
            SELECT id, name, contact_email, tax_id, payment_terms
            FROM providers
            WHERE id = :id
            """
        )
        .bind("id", id)
        .map { row, _ ->
            Provider(
                id = row.get("id", UUID::class.java)!!,
                name = row.get("name", String::class.java)!!,
                contactEmail = row.get("contact_email", String::class.java)!!,
                taxId = row.get("tax_id", String::class.java)!!,
                paymentTerms = row.get("payment_terms", String::class.java)!!
            )
        }
        .one()
        .awaitSingleOrNull()
    }

    suspend fun findAll(): List<Provider> {
        return readDatabaseClient.sql(
            """
            SELECT id, name, contact_email, tax_id, payment_terms
            FROM providers
            """
        )
        .map { row, _ ->
            Provider(
                id = row.get("id", UUID::class.java)!!,
                name = row.get("name", String::class.java)!!,
                contactEmail = row.get("contact_email", String::class.java)!!,
                taxId = row.get("tax_id", String::class.java)!!,
                paymentTerms = row.get("payment_terms", String::class.java)!!
            )
        }
        .all()
        .asFlow()
        .toList()
    }
}
