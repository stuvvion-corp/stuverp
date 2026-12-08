package org.stuvvion.stuverp.infrastructure.persistence.repository.customer

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.core.model.customer.Customer
import org.stuvvion.stuverp.core.enums.type.CustomerType
import org.stuvvion.stuverp.core.enums.type.IdentificationType
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import java.time.Instant
import java.util.UUID

@Repository
class R2DBCCustomerReadRepository(
    @Qualifier("readDatabaseClient")
    private val readDatabaseClient: DatabaseClient
) {
    private val mapper = { row: io.r2dbc.spi.Row, _: io.r2dbc.spi.RowMetadata? ->
        Customer(
            id = row.get("id", UUID::class.java)!!,
            tenantId = row.get("tenant_id", UUID::class.java)!!,
            identificationType = IdentificationType.valueOf(row.get("identification_type", String::class.java)!!),
            taxId = row.get("tax_id", String::class.java),
            name = row.get("name", String::class.java)!!,
            tradeName = row.get("trade_name", String::class.java),
            email = row.get("email", String::class.java)!!,
            phone = row.get("phone", String::class.java),
            street = row.get("street", String::class.java),
            city = row.get("city", String::class.java),
            state = row.get("state", String::class.java),
            country = row.get("country", String::class.java) ?: "EC",
            postalCode = row.get("postal_code", String::class.java),
            customerType = CustomerType.valueOf(row.get("customer_type", String::class.java) ?: "NATIONAL"),
            isAccountingObligated = row.get("is_accounting_obligated", java.lang.Boolean::class.java) as? Boolean ?: false,
            retainsVat = row.get("retains_vat", java.lang.Boolean::class.java) as? Boolean ?: false,
            retainsIncomeTax = row.get("retains_income_tax", java.lang.Boolean::class.java) as? Boolean ?: false,
            isActive = row.get("is_active", java.lang.Boolean::class.java) as? Boolean ?: true,
            createdAt = row.get("created_at", Instant::class.java)!!,
            updatedAt = row.get("updated_at", Instant::class.java)!!
        )
    }

    private companion object {
        const val BASE = "SELECT * FROM customers"
    }

    suspend fun findById(id: UUID): Customer? =
        readDatabaseClient.sql("$BASE WHERE id = :id")
            .bind("id", id).map(mapper).one().awaitSingleOrNull()

    suspend fun findAllByTenantId(tenantId: UUID): List<Customer> =
        readDatabaseClient.sql("$BASE WHERE tenant_id = :tenantId ORDER BY created_at DESC")
            .bind("tenantId", tenantId).map(mapper).all().asFlow().toList()
}